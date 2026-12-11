#!/usr/bin/env python3
"""Opt-in real-device test for the actual root helper shipped in an APK.

python3 tests/test-download-cache.py --serial SERIAL --apk build/Fallen-Leaves-Lite.apk

Requires an already authorized root shell and an existing Download directory on
ext4 or F2FS. All listings and eviction requests use disposable test files only.
"""
import argparse
import hashlib
from pathlib import Path
import re
import secrets
import shlex
import subprocess
import tempfile
import zipfile


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--serial', required=True)
    parser.add_argument('--apk', required=True, type=Path)
    args = parser.parse_args()
    adb = ['adb', '-s', args.serial]

    def shell(command, *, root=False, check=True):
        command = 'su -c ' + shlex.quote(command) if root else command
        return subprocess.run(adb + ['shell', command], capture_output=True, text=True,
                              timeout=90, check=check)

    abi = shell('getprop ro.product.cpu.abi').stdout.strip()
    user = shell('am get-current-user').stdout.strip()
    assert abi in ('arm64-v8a', 'armeabi-v7a', 'x86', 'x86_64') and re.fullmatch(r'[0-9]{1,5}', user)
    assert shell('id -u', root=True).stdout.strip() == '0'
    name = 'leaf-cache-test-' + secrets.token_hex(16)
    data = '/data/local/tmp/' + name
    folder = '/data/media/' + user + '/Download/' + name
    parent = name.encode().hex()
    binary = data + '/tool'
    shell('umask 077 && mkdir ' + data)
    created = False
    try:
        shell('umask 077 && mkdir ' + folder, root=True)
        created = True
        with tempfile.TemporaryDirectory() as temp:
            local = Path(temp)
            with zipfile.ZipFile(args.apk) as apk:
                helper = apk.read('lib/' + abi + '/libfallenrootfile.so')
            (local / 'tool').write_bytes(helper)
            contents = secrets.token_bytes(4 * 1024 * 1024)
            (local / 'bytes').write_bytes(contents)
            for item in ('bytes','tool'):
                subprocess.run(adb + ['push', local / item, data + '/' + item], check=True, capture_output=True)
        shell('chmod 700 ' + binary)
        shell(f'cd {folder} && mkdir pages && dd if={data}/bytes of=file bs=32768 conv=fsync'
              ' && ln -s file link && touch h1 && ln h1 h2', root=True)

        def invoke(operation, path, *parts, check=True):
            command = shlex.join([binary, operation, user, path, *parts])
            return shell(command, root=True, check=check)

        rows = [line.split() for line in invoke('list', parent, '-').stdout.splitlines()]
        by_name = {bytes.fromhex(row[1]).decode(): row for row in rows}
        assert set(by_name) == {'pages','file'}
        item = by_name['file']
        shell('cat ' + folder + '/file >/dev/null', root=True)
        unit = 1024 * 1024
        for offset, length in (('-1', '4096'), ('0', '0'), ('2', '1'),
                               (str(len(contents)), '4096'), ('0', str(129 * unit)),
                               ('9223372036854775808', '4096')):
            assert invoke('evict-range', parent, item[1], item[3], offset, length, check=False).returncode
        for operation in ('profile-range', 'profile-detailed'):
            fields = invoke(operation, parent, item[1], item[3], str(unit - 1), str(unit + 2)).stdout.split()
            assert len(fields) == 17 and fields[0] == 'PROFILE'
            start, span, page, *stats = map(int, fields[1:])
            assert start == unit - page and start + span == 2 * unit + 1
            counts = stats[5:]
            assert min(counts) >= 0 and sum(counts) == (span + page - 1) // page
            assert stats[:5] == [-1] * 5 or (operation == 'profile-detailed' and min(stats[:5]) >= 0)
        # Repeated previews must leave both selected and neighbouring pages resident.
        # Inward alignment must discard neither of the two adjacent partially selected pages.
        ranged = invoke('evict-range', parent, item[1], item[3], str(unit - 1), str(unit + 2)).stdout.split()
        assert ranged[0] == 'RANGE'
        file_size, page_size, covered, hot, remaining, offset = map(int, ranged[1:])
        assert file_size == len(contents) and offset == unit and covered == unit
        assert hot == unit // page_size and 0 <= remaining <= hot
        fields = invoke('evict', parent, item[1], item[3]).stdout.split()
        assert fields[0] == 'DONE'
        size, page, span, before, after = map(int, fields[1:])
        assert size == span == len(contents) and page == page_size
        assert before == (span + page - 1) // page - (hot - remaining) and 0 <= after <= before
        unaffected = before - remaining
        assert unaffected == (len(contents) - unit) // page_size
        print(f'Range [1 MiB, 2 MiB): {hot} → {remaining} pages; {unaffected} outside still resident.')
        # Rewarm once to keep the independent whole-file regression on the same starting state.
        shell('cat ' + folder + '/file >/dev/null', root=True)
        fields = invoke('evict', parent, item[1], item[3]).stdout.split()
        assert fields[0] == 'DONE'
        size, page, span, before, after = map(int, fields[1:])
        assert size == span == len(contents) and before == (span + page - 1) // page and 0 <= after <= before
        digest = shell('sha256sum ' + folder + '/file', root=True).stdout.split()[0]
        assert digest == hashlib.sha256(contents).hexdigest()
        assert shell('stat -c %s ' + folder + '/file', root=True).stdout.strip() == str(size)
        assert invoke('evict', parent, 'link'.encode().hex(), item[3], check=False).returncode
        assert invoke('evict-range', parent, 'link'.encode().hex(), item[3], '0', str(unit), check=False).returncode
        assert invoke('profile-detailed', parent, 'link'.encode().hex(), item[3], '0', str(unit), check=False).returncode
        assert invoke('list', parent + '/2e2e', '-', check=False).returncode
        shell(f'cd {folder} && mv file original && cp {data}/bytes file', root=True)
        assert invoke('evict', parent, item[1], item[3], check=False).returncode
        assert invoke('evict-range', parent, item[1], item[3], '0', str(unit), check=False).returncode
        assert invoke('profile-range', parent, item[1], item[3], '0', str(unit), check=False).returncode
        shell(f'cd {folder}/pages && i=96; while [ "$i" -ge 1 ]; do touch "p$i"; i=$((i-1)); done'
              ' && ln -s p1 z-last-link', root=True)
        sub = parent + '/' + 'pages'.encode().hex()
        full = invoke('list', sub, '-').stdout.splitlines()
        assert len(full) == 96 and all(row.startswith('F ') for row in full), 'phantom next page'
        shell(f'cd {folder}/pages && touch p97 p98 p99', root=True)
        first = invoke('list', sub, '-').stdout.splitlines()
        assert len(first) == 97 and first[-1].startswith('N ')
        cursor = first[-1].split()[1]
        assert cursor.split('_', 1)[0] == first[-2].split()[1]
        second = invoke('list', sub, cursor).stdout.splitlines()
        names = [bytes.fromhex(row.split()[1]).decode() for row in first[:-1] + second]
        assert names == sorted(f'p{i}' for i in range(1, 100)), 'page entries missing, repeated or unordered'
        shell('touch ' + folder + '/pages/changed', root=True)
        assert invoke('list', sub, cursor, check=False).returncode
        print(f'Download-cache guards passed. Measured {before} → {after} pages of {page} bytes, file intact.')
    finally:
        if created:
            shell(f'cd {folder} && rm -f bytes file original h1 h2 link && if [ -d pages ]; then '
                  'i=1; while [ "$i" -le 99 ]; do rm -f "pages/p$i"; i=$((i+1)); done; '
                  'rm -f pages/changed pages/z-last-link && rmdir pages; fi && rmdir ' + folder, root=True)
        shell('cd ' + data + ' && rm -f bytes tool && rmdir ' + data)


if __name__ == '__main__':
    main()
