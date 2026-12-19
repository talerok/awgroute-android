#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
ref=0b3dfaab51561c3d90432d29d3c192018c400138
hash=9d9950b84bc2df0b09b6bb6d2933ef8779a799682057577fb7ce08fb9568724f
archive="$root/.build/$ref.tar.gz"
mkdir -p "$root/.build"
source_dir="$(mktemp -d "$root/.build/box.XXXXXXXX")"
trap 'rm -rf -- "$source_dir"' EXIT
ndk="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}"
case "$(uname)" in
  Darwin) host=darwin-x86_64 ;;
  Linux) host=linux-x86_64 ;;
  *) echo 'Use macOS or Linux to build the Android backend' >&2; exit 1 ;;
esac
mkdir -p "$source_dir/cmd/awgroute"
if [[ ! -f "$archive" ]]; then
  curl -fsSL --retry 3 "https://codeload.github.com/hoaxisr/amnezia-box/tar.gz/$ref" -o "$source_dir/source.tar.gz"
  mv "$source_dir/source.tar.gz" "$archive"
fi
echo "$hash  $archive" | shasum -a 256 -c -
tar xzf "$archive" -C "$source_dir" --strip-components=1
cp "$root/backend/"*.go "$root/backend/"*.c "$source_dir/cmd/awgroute/"
cd "$source_dir"
export CGO_ENABLED=1 GOOS=android
for abi in arm64-v8a x86_64; do
  case "$abi" in
    arm64-v8a) export GOARCH=arm64; target=aarch64 ;;
    x86_64) export GOARCH=amd64; target=x86_64 ;;
  esac
  export CC="$ndk/toolchains/llvm/prebuilt/$host/bin/$target-linux-android31-clang"
  out="${1:-$root/app/build/generated/jniLibs}/$abi"
  mkdir -p "$out"
  go build -mod=readonly -trimpath -tags with_gvisor,with_awg -buildmode=c-shared \
    -ldflags="-s -w -X github.com/sagernet/sing-box/constant.Version=$ref" \
    -o "$out/libawgroute.so" ./cmd/awgroute
done
