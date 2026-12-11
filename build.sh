#!/usr/bin/env bash
set -euo pipefail
export TZ=UTC

project_dir=$(cd -- "$(dirname -- "$0")" && pwd -P)
shared_dir="$project_dir/app/src/main"
build_dir="$project_dir/build"
mode=${1:-release}
edition=${2:-standard}

die() {
    printf 'Fallen Leaves build: %s\n' "$*" >&2
    exit 1
}

if [[ $# -gt 2 || ( $mode != release && $mode != debug ) ]]; then
    die "usage: $0 [release|debug] [standard|lite]"
fi
case $edition in
    standard|everyday)
        edition=standard
        source_dir="$project_dir/everyday/src/main"
        package=dev.pagetrim.everyday
        apk_base=Fallen-Leaves
        lockfile="$project_dir/everyday/dependencies.lock"
        ;;
    lite|professional)
        edition=lite
        source_dir="$shared_dir"
        package=dev.pagetrim.app
        apk_base=Fallen-Leaves-Lite
        lockfile="$project_dir/dependencies.lock"
        ;;
    *) die "unknown edition: $edition" ;;
esac

sdk_dir=
for candidate in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" \
    "$HOME/Library/Android/sdk" "$HOME/Android/Sdk" \
    /opt/homebrew/share/android-commandlinetools /opt/homebrew/share/android-sdk; do
    if [[ -n $candidate && -f $candidate/platforms/android-37.2/android.jar && \
        -x $candidate/build-tools/37.0.0/aapt2 ]]; then
        sdk_dir=$candidate
        break
    fi
done
[[ -n $sdk_dir ]] || die 'set ANDROID_HOME to an SDK with platform android-37.2 and build-tools 37.0.0'

android_jar="$sdk_dir/platforms/android-37.2/android.jar"
build_tools="$sdk_dir/build-tools/37.0.0"
lambda_stubs="$build_tools/core-lambda-stubs.jar"
for tool in aapt2 aidl d8 zipalign apksigner; do
    [[ -x $build_tools/$tool ]] || die "missing $build_tools/$tool"
done
[[ -f $lambda_stubs ]] || die "missing $lambda_stubs"

javac=javac
jar=jar
keytool=keytool
if [[ -n ${JAVA_HOME:-} ]]; then
    javac="$JAVA_HOME/bin/javac"
    jar="$JAVA_HOME/bin/jar"
    keytool="$JAVA_HOME/bin/keytool"
fi
for tool in "$javac" "$jar" "$keytool" openssl curl zip unzip; do
    command -v "$tool" >/dev/null || die "missing $tool"
done
[[ -f $source_dir/AndroidManifest.xml && -d $source_dir/java && -d $source_dir/res ]] || \
    die 'expected app/src/main/AndroidManifest.xml, java/ and res/'

mkdir -p -- "$build_dir"
stage=$(mktemp -d "$build_dir/.stage.XXXXXXXX")
signing_stage=
cleanup() {
    rm -rf -- "$stage"
    if [[ -n $signing_stage ]]; then
        rm -rf -- "$signing_stage"
    fi
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

mkdir -- "$stage/generated" "$stage/classes" "$stage/dex"
ndk_dir=${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-"$sdk_dir/ndk/27.2.12479018"}}
case $(uname -s) in
    Darwin) ndk_host=darwin-x86_64 ;;
    Linux) ndk_host=linux-x86_64 ;;
    *) die 'the native helper requires the Android NDK host tools for macOS or Linux' ;;
esac
clang_bin="$ndk_dir/toolchains/llvm/prebuilt/$ndk_host/bin"
[[ -x $clang_bin/clang ]] || die 'install Android NDK 27.2.12479018 or set ANDROID_NDK_HOME'
"$build_tools/aapt2" compile --dir "$source_dir/res" -o "$stage/resources.zip"
link_args=(
    -I "$android_jar" --manifest "$source_dir/AndroidManifest.xml"
    --java "$stage/generated" -o "$stage/unsigned.apk"
)
if [[ $mode == debug ]]; then
    link_args+=(--debug-mode)
fi
if [[ -d $source_dir/assets ]]; then
    link_args+=(-A "$source_dir/assets")
fi
"$build_tools/aapt2" link "${link_args[@]}" "$stage/resources.zip"

badging=$("$build_tools/aapt2" dump badging "$stage/unsigned.apk")
[[ $badging == "package: name='$package'"* ]] || die "expected manifest package $package"
min_sdk=$(printf '%s\n' "$badging" | sed -n "s/^minSdkVersion:'\([0-9][0-9]*\)'$/\1/p")
[[ -n $min_sdk ]] || die 'unable to read the minimum SDK from the linked manifest'

for abi in arm64-v8a armeabi-v7a x86_64 x86; do
    case $abi in
        arm64-v8a) target=aarch64-linux-android ;;
        armeabi-v7a) target=armv7a-linux-androideabi ;;
        x86_64) target=x86_64-linux-android ;;
        x86) target=i686-linux-android ;;
    esac
    mkdir -p "$stage/lib/$abi"
    cc="$clang_bin/${target}${min_sdk}-clang"
    flags=(-std=c11 -D_GNU_SOURCE -D_FILE_OFFSET_BITS=64 -Os -Wall -Wextra -Werror
           -Wl,-z,max-page-size=16384 -Wl,-z,relro,-z,now -s)
    if [[ $edition == lite ]]; then
        "$cc" "${flags[@]}" -fPIE -pie "$source_dir/c/ashmem_tool.c" -o "$stage/lib/$abi/libfallenashmem.so"
        "$cc" "${flags[@]}" -fPIE -pie "$source_dir/c/target_pages.c" -o "$stage/lib/$abi/libfallenpages.so"
        "$cc" "${flags[@]}" -fPIE -pie "$source_dir/c/root_file.c" -o "$stage/lib/$abi/libfallenrootfile.so"
        "$cc" "${flags[@]}" -fPIC -shared "$source_dir/c/file_cache.c" -o "$stage/lib/$abi/libfallenfilecache.so"
    fi
    "$cc" "${flags[@]}" -fPIC -shared "$shared_dir/c/allocator.c" -ldl -o "$stage/lib/$abi/libfallenallocator.so"
done

# Each edition declares its own runtime dependencies.
# Verify even offline cache hits. Only atomically publish complete, verified downloads.
deps="$build_dir/dependencies"
mkdir -p "$deps"
jars=()
while read -r digest url; do
    file=${url##*/}
    artifact="$deps/$file"
    if [[ ! -f $artifact ]]; then
        curl --fail --silent --show-error --location --retry 2 --max-time 120 "$url" -o "$stage/$file"
        actual=$(openssl dgst -sha256 "$stage/$file" | awk '{print $NF}')
        [[ $actual == "$digest" ]] || die "download checksum mismatch for $file"
        mv -f "$stage/$file" "$artifact"
    fi
    actual=$(openssl dgst -sha256 "$artifact" | awk '{print $NF}')
    [[ $actual == "$digest" ]] || die "cached dependency checksum mismatch for $artifact"
    if [[ $file == *.aar ]]; then
        unzip -p "$artifact" classes.jar > "$stage/${file%.aar}.jar"
        jars+=("$stage/${file%.aar}.jar")
    else
        jars+=("$artifact")
    fi
done < "$lockfile"
classpath=$(IFS=:; printf '%s' "${jars[*]}")
if [[ $edition == lite ]]; then
    "$build_tools/aidl" "-p$sdk_dir/platforms/android-37.2/framework.aidl" \
        "-I$source_dir/aidl" "-o$stage/generated" "$source_dir/aidl/dev/pagetrim/app/IAppShell.aidl"
fi

find "$source_dir/java" "$stage/generated" -type f -name '*.java' -print0 > "$stage/sources"
[[ -s $stage/sources ]] || die 'no Java source files found'
sources=()
while IFS= read -r -d '' source; do
    sources+=("$source")
done < "$stage/sources"

if [[ $edition == standard ]]; then
    for name in BackgroundEligibility ByteSize History MemStats ProcessMemory StorageBreakdown StorageController StorageRanking StorageReview StorageReviewPolicy StorageSpace; do
        sources+=("$shared_dir/java/dev/pagetrim/app/$name.java")
    done
    sources+=("$shared_dir/java/io/github/rootleaf/ui/UiMotion.java"
              "$shared_dir/java/io/github/rootleaf/ui/SlidingSelection.java")
fi

debug_info=-g:none
if [[ $mode == debug ]]; then
    debug_info=-g
fi
"$javac" -encoding UTF-8 -source 8 -target 8 "$debug_info" \
    -bootclasspath "$android_jar:$lambda_stubs" -classpath "$classpath" -d "$stage/classes" "${sources[@]}"
"$jar" cf "$stage/classes.jar" -C "$stage/classes" .
"$build_tools/d8" "--$mode" --min-api "$min_sdk" --lib "$android_jar" \
    --output "$stage/dex" "$stage/classes.jar" "${jars[@]}"
# Stable ZIP metadata makes signed release rebuilds comparable across clean directories.
touch -t 200901010000.00 "$stage/dex/"*.dex "$stage"/lib/*/*.so
zip -Xq -j "$stage/unsigned.apk" "$stage/dex/"*.dex
(cd "$stage" && zip -Xq unsigned.apk lib/*/*.so)
"$build_tools/zipalign" -P 16 -f 4 "$stage/unsigned.apk" "$stage/aligned.apk"

signing_dir=${FALLEN_LEAVES_SIGNING_DIR:-${PAGETRIM_SIGNING_DIR:-"${XDG_DATA_HOME:-$HOME/.local/share}/pagetrim/signing"}}
(umask 077 && mkdir -p -- "$signing_dir")
signing_dir=$(cd -- "$signing_dir" && pwd -P)
case "$signing_dir/" in
    "$project_dir/"*) die 'the signing directory must be outside the project' ;;
esac

password="$signing_dir/$mode.password"
keystore="$signing_dir/$mode.p12"
if [[ ! -f $password || ! -f $keystore ]]; then
    signing_stage=$(mktemp -d "$signing_dir/.signer.XXXXXXXX")
    if [[ ! -f $password ]]; then
        [[ ! -e $keystore ]] || die 'existing keystore password is missing'
        (umask 077 && openssl rand -hex 32 > "$signing_stage/password")
        ln -- "$signing_stage/password" "$password" 2>/dev/null || [[ -f $password ]] || \
            die 'could not store the signing password'
    fi
    if [[ ! -f $keystore ]]; then
        (umask 077 && "$keytool" -genkeypair -noprompt -storetype PKCS12 \
            -keystore "$signing_stage/key.p12" -storepass:file "$password" \
            -alias pagetrim -keyalg RSA -keysize 3072 -validity 10000 \
            -dname "CN=Fallen Leaves $mode")
        ln -- "$signing_stage/key.p12" "$keystore" 2>/dev/null || [[ -f $keystore ]] || \
            die 'could not store the signing keystore'
    fi
fi

debuggable=false
apk="$build_dir/$apk_base.apk"
if [[ $mode == debug ]]; then
    debuggable=true
    apk="$build_dir/$apk_base-debug.apk"
fi
"$build_tools/apksigner" sign --ks "$keystore" --ks-type PKCS12 --ks-key-alias pagetrim \
    --ks-pass "file:$password" --debuggable-apk-permitted "$debuggable" \
    --v4-signing-enabled false --out "$stage/signed.apk" "$stage/aligned.apk"
"$build_tools/apksigner" verify "$stage/signed.apk"
"$build_tools/zipalign" -c -P 16 4 "$stage/signed.apk"

mv -f -- "$stage/signed.apk" "$apk"
printf '%s\n' "$apk"
