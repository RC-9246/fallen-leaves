// This library works only on a descriptor already opened read-only by the system picker.
#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/vfs.h>
#include <unistd.h>

enum operation { INSPECT = 0, EVICT = 1, SYNC_FILE = 2, EVICT_RANGE = 3, PROFILE = 4 };

static jlongArray fail(JNIEnv *env, const char *detail, int err) {
    char message[320];
    if (err == 0) snprintf(message, sizeof(message), "%s", detail);
    else snprintf(message, sizeof(message), "%s（errno %d）", detail, err);
    jclass exception = (*env)->FindClass(env, "java/io/IOException");
    if (exception) (*env)->ThrowNew(env, exception, message);
    return NULL;
}

static int local_path(const char *path) {
    static const char *const allowed[] = {
        "/storage/", "/mnt/user/", "/mnt/runtime/", "/mnt/pass_through/",
        "/mnt/media_rw/", "/mnt/installer/", "/mnt/androidwritable/"
    };
    for (size_t i = 0; i < sizeof(allowed) / sizeof(allowed[0]); ++i)
        if (strncmp(path, allowed[i], strlen(allowed[i])) == 0) return 1;
    return 0;
}

// FUSE can represent either emulated storage or a proxy/computed document.
// Even for local FUSE descriptors, the lower backing cache isn't measurable here.
static int classify_filesystem(int fd, const char *fdpath) {
    struct statfs fs;
    if (fstatfs(fd, &fs) != 0) return 0;
    switch ((uint32_t)fs.f_type) {
    case 0xef53:     // ext2/3/4
    case 0xf2f52010: // F2FS
    case 0x2011bab0: // exFAT
    case 0x4d44:     // FAT
    case 0xe0f5e1e2: // EROFS
        return 1;
    case 0x65735546: // FUSE
    case 0x5dca2df5: { // sdcardfs
        char path[PATH_MAX];
        ssize_t len = readlink(fdpath, path, sizeof(path) - 1);
        if (len <= 0 || len == (ssize_t)(sizeof(path) - 1)) return 0;
        path[len] = '\0';
        return local_path(path) ? 2 : 0;
    }
    default:
        return 0;
    }
}

static int credible(const struct stat *st, const char *fdpath) {
    // Linux may return an all-ones vector if mincore's inode ownership/write check fails.
    // access() uses the real identity. Only rely on it with the normal app's matching IDs.
    return st->st_uid == geteuid()
        || (getuid() == geteuid() && getgid() == getegid() && access(fdpath, W_OK) == 0);
}

#include "file_residency.h"

static jlongArray access_file(JNIEnv *env, jint fd, jint mode, jlong requested, jlong length, int detailed) {
    struct stat before, after;
    if (fstat(fd, &before) < 0) return fail(env, "无法核实文件身份。", errno);
    if (!S_ISREG(before.st_mode) || before.st_size < 0 || lseek(fd, 0, SEEK_CUR) < 0)
        return fail(env, "请选择可定位的本机普通文件。管道或虚拟文档无法定向处理。", 0);
    int flags = fcntl(fd, F_GETFL);
    if (flags < 0 || (flags & O_ACCMODE) != O_RDONLY)
        return fail(env, "未取得预期的只读文件描述符。", 0);
    char fdpath[64];
    snprintf(fdpath, sizeof(fdpath), "/proc/self/fd/%d", fd);
    int storage = classify_filesystem(fd, fdpath);
    if (!storage) return fail(env, "未识别为直接本机文件或本机共享存储，已跳过。", 0);
    long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0 || page_size > (1 << 20))
        return fail(env, "系统页大小无法核实。", 0);
    const off_t max_sample = LEAF_SAMPLE_LIMIT;
    size_t bytes = before.st_size < max_sample ? (size_t)before.st_size : (size_t)max_sample;
    off_t start = 0;
    if (mode == PROFILE) {
        if (storage == 2) return fail(env, "共享存储视图不能证明后端文件驻留。Download 中的文件可以使用 Root 区间分布。", 0);
        if (!credible(&before, fdpath)) return fail(env, "当前身份无法取得可信的驻留分布。", 0);
        if (!leaf_profile_window(before.st_size, requested, length, page_size, &start, &bytes))
            return fail(env, "无法核对所选预览区间。", 0);
        int64_t values[LEAF_PROFILE_FIELDS];
        if (!leaf_profile(fd, start, bytes, page_size, detailed, values))
            return fail(env, "文件系统无法提供完整的驻留分布。", 0);
        if (fstat(fd, &after) || !leaf_same_stat(&before, &after) || !credible(&after, fdpath))
            return fail(env, "测量期间文件状态变化，已舍弃此次分布。", 0);
        jlong wire[LEAF_PROFILE_FIELDS];
        for (int i = 0; i < LEAF_PROFILE_FIELDS; ++i) wire[i] = values[i];
        jlongArray result = (*env)->NewLongArray(env, LEAF_PROFILE_FIELDS);
        if (result) (*env)->SetLongArrayRegion(env, result, 0, LEAF_PROFILE_FIELDS, wire);
        return result;
    }
    if (mode == EVICT_RANGE && !leaf_page_range(before.st_size, requested, length, page_size, &start, &bytes))
        return fail(env, "所选区间超出文件、超过 128 MiB 或未包含完整的系统页。", 0);
    jlong result[] = { before.st_size, page_size, (jlong)bytes, -1, -1, 0, storage == 2, start };
    if (mode == SYNC_FILE) {
        int rc;
        do { rc = fsync(fd); } while (rc != 0 && errno == EINTR);
        if (rc != 0) return fail(env, "文件系统拒绝同步此文件。", errno);
    } else {
        if (storage == 1 && credible(&before, fdpath))
            result[3] = leaf_sample(fd, start, bytes, (size_t)page_size);
        if ((mode == EVICT || mode == EVICT_RANGE) && before.st_size != 0) {
            // len=0 advises through EOF. The kernel may skip busy/dirty pages.
            if (fstat(fd, &after) != 0 || !leaf_same_stat(&before, &after))
                return fail(env, "执行前文件已变化，请重新选择。", 0);
            int rc = posix_fadvise(fd, start, mode == EVICT_RANGE ? (off_t)bytes : 0, POSIX_FADV_DONTNEED);
            if (rc) return fail(env, "文件系统拒绝文件缓存逐出建议。", rc);
            if (result[3] >= 0) result[4] = leaf_sample(fd, start, bytes, (size_t)page_size);
        }
        if (fstat(fd, &after) != 0 || !leaf_same_stat(&before, &after)) result[5] = 1;
        else if (result[3] >= 0 && !credible(&after, fdpath)) result[3] = result[4] = -1;
    }
    jsize count = mode == EVICT_RANGE ? 8 : 7;
    jlongArray output = (*env)->NewLongArray(env, count);
    if (output) (*env)->SetLongArrayRegion(env, output, 0,
        count, result);
    return output;
}

JNIEXPORT jlongArray JNICALL
Java_dev_pagetrim_app_FilesScope_operate(JNIEnv *env, jclass unused, jint fd, jint mode) {
    (void)unused;
    if (mode < INSPECT || mode > SYNC_FILE) return fail(env, "未知的文件操作。", 0);
    return access_file(env, fd, mode, 0, 0, 0);
}

JNIEXPORT jlongArray JNICALL
Java_dev_pagetrim_app_FilesScope_operateRange(JNIEnv *env, jclass unused, jint fd,
                                              jlong requested, jlong length) {
    (void)unused;
    return access_file(env, fd, EVICT_RANGE, requested, length, 0);
}

JNIEXPORT jlongArray JNICALL
Java_dev_pagetrim_app_FilesScope_profileRange(JNIEnv *env, jclass unused, jint fd,
                                               jlong requested, jlong length, jboolean detailed) {
    (void)unused;
    return access_file(env, fd, PROFILE, requested, length, detailed);
}
