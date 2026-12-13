#!/usr/bin/env bash
# Downloads what the APK bundles for one CPU type:
#   - proot, its loader and libtalloc, from Termux's package repository
#   - Ubuntu 24.04 "base" root filesystem, from cdimage.ubuntu.com (checksum-verified)
# Usage: scripts/fetch-deps.sh [arm64-v8a|x86_64]
set -euo pipefail

ABI="${1:-arm64-v8a}"
case "$ABI" in
  arm64-v8a) TERMUX_ARCH=aarch64; UBUNTU_ARCH=arm64 ;;
  x86_64)    TERMUX_ARCH=x86_64;  UBUNTU_ARCH=amd64 ;;
  *) echo "Unsupported ABI: $ABI" >&2; exit 1 ;;
esac

PROJECT="$(cd "$(dirname "$0")/.." && pwd)"
JNI="$PROJECT/app/src/main/jniLibs/$ABI"
ASSETS="$PROJECT/app/src/main/assets"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# Only the ABI being built should be packaged.
rm -rf "$PROJECT/app/src/main/jniLibs"
mkdir -p "$JNI" "$ASSETS"

# --- proot + libtalloc from Termux ------------------------------------------
TERMUX_REPO="https://packages.termux.dev/apt/termux-main"
curl -fsSL --retry 3 "$TERMUX_REPO/dists/stable/main/binary-$TERMUX_ARCH/Packages" -o "$WORK/Packages"

pkg_field() { # pkg_field <package> <Field>
  awk -v pkg="$1" -v field="$2" '
    BEGIN { RS = ""; FS = "\n" }
    {
      name = ""; val = ""
      for (i = 1; i <= NF; i++) {
        if ($i ~ /^Package: /) name = substr($i, 10)
        if (index($i, field ": ") == 1) val = substr($i, length(field) + 3)
      }
      if (name == pkg) { print val; exit }
    }' "$WORK/Packages"
}

for pkg in proot libtalloc libandroid-shmem; do
  file="$(pkg_field "$pkg" Filename)"
  [ -n "$file" ] || { echo "Package $pkg not found in Termux repo" >&2; exit 1; }
  echo "Termux $pkg: $file (depends: $(pkg_field "$pkg" Depends))"
  curl -fsSL --retry 3 "$TERMUX_REPO/$file" -o "$WORK/$pkg.deb"
  mkdir -p "$WORK/$pkg"
  dpkg-deb -x "$WORK/$pkg.deb" "$WORK/$pkg"
done

PREFIX_DIR="data/data/com.termux/files/usr"
cp "$WORK/proot/$PREFIX_DIR/bin/proot" "$JNI/libproot.so"
cp "$WORK/proot/$PREFIX_DIR/libexec/proot/loader" "$JNI/libproot-loader.so"
talloc="$(find "$WORK/libtalloc/$PREFIX_DIR/lib" -name 'libtalloc.so*' -type f | head -n 1)"
[ -n "$talloc" ] || { echo "libtalloc.so not found in package" >&2; exit 1; }
cp "$talloc" "$JNI/libtalloc.so"
cp "$WORK/libandroid-shmem/$PREFIX_DIR/lib/libandroid-shmem.so" "$JNI/libandroid-shmem.so"
chmod 755 "$JNI"/*.so

# Every library these need must be an Android system library or one we bundle.
if command -v readelf >/dev/null; then
  for bin in "$JNI"/*.so; do
    for lib in $(readelf -d "$bin" | sed -n 's/.*Shared library: \[\(.*\)\]/\1/p'); do
      echo "$(basename "$bin") needs $lib"
      case "$lib" in
        libc.so|libdl.so|libm.so|liblog.so|libtalloc.so.2|libandroid-shmem.so) ;;
        *) echo "Unexpected library dependency: $lib" >&2; exit 1 ;;
      esac
    done
  done
fi

# --- Ubuntu base root filesystem --------------------------------------------
UBUNTU_BASE="https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release"
curl -fsSL --retry 3 "$UBUNTU_BASE/" -o "$WORK/index.html"
ROOTFS_FILE="$(grep -oE "ubuntu-base-24\.04(\.[0-9]+)?-base-${UBUNTU_ARCH}\.tar\.gz" "$WORK/index.html" | sort -uV | tail -n 1)"
[ -n "$ROOTFS_FILE" ] || { echo "Ubuntu base tarball not found" >&2; exit 1; }
echo "Ubuntu base: $ROOTFS_FILE"
curl -fsSL --retry 3 "$UBUNTU_BASE/SHA256SUMS" -o "$WORK/SHA256SUMS"
curl -fsSL --retry 3 "$UBUNTU_BASE/$ROOTFS_FILE" -o "$ASSETS/rootfs.tgz"
expected="$(grep -E "[ *]$ROOTFS_FILE\$" "$WORK/SHA256SUMS" | awk '{print $1}')"
actual="$(sha256sum "$ASSETS/rootfs.tgz" | awk '{print $1}')"
[ -n "$expected" ] && [ "$expected" = "$actual" ] || { echo "Checksum mismatch for $ROOTFS_FILE" >&2; exit 1; }
tar -tzf "$ASSETS/rootfs.tgz" | wc -l | tr -d ' ' > "$ASSETS/rootfs.count"

# --- JetBrains Mono (SIL Open Font License) for the terminal ------------------
mkdir -p "$ASSETS/fonts"
if curl -fsSL --retry 3 -o "$WORK/jbmono.zip" \
    https://github.com/JetBrains/JetBrainsMono/releases/download/v2.304/JetBrainsMono-2.304.zip; then
  unzip -o -j -q "$WORK/jbmono.zip" fonts/ttf/JetBrainsMono-Regular.ttf OFL.txt -d "$ASSETS/fonts" \
    && mv "$ASSETS/fonts/OFL.txt" "$ASSETS/fonts/JetBrainsMono-OFL.txt" \
    || echo "Warning: couldn't unpack JetBrains Mono; the app will use the system monospace font"
else
  echo "Warning: couldn't download JetBrains Mono; the app will use the system monospace font"
fi

echo "Done: $(ls "$JNI" | tr '\n' ' '), rootfs $(du -h "$ASSETS/rootfs.tgz" | cut -f1), $(cat "$ASSETS/rootfs.count") entries"
