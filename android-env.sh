# Umgebung zum Bauen der Scalable-CLI für Android (arm64).
# ANDROID_HOME bzw. ANDROID_NDK_HOME vorher setzen, falls das SDK woanders liegt.
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
if [ -z "${ANDROID_NDK_HOME:-}" ]; then
  ANDROID_NDK_HOME="$(ls -d "$ANDROID_HOME"/ndk/* 2>/dev/null | sort -V | tail -1)"
  export ANDROID_NDK_HOME
fi
TC="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
export PATH="$HOME/.cargo/bin:$PATH"
export CC_aarch64_linux_android="$TC/aarch64-linux-android29-clang"
export CXX_aarch64_linux_android="$TC/aarch64-linux-android29-clang++"
export AR_aarch64_linux_android="$TC/llvm-ar"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$TC/aarch64-linux-android29-clang"
