#!/usr/bin/env bash
# Baut die Scalable-CLI für Android (arm64) und legt sie als libsc.so in die App.
set -euo pipefail
cd "$(dirname "$0")"
source ./android-env.sh
(cd scalable-cli && cargo build --locked --release --features channel-prod --bin sc --target aarch64-linux-android)
mkdir -p android/app/src/main/jniLibs/arm64-v8a
cp scalable-cli/target/aarch64-linux-android/release/sc android/app/src/main/jniLibs/arm64-v8a/libsc.so
echo "libsc.so aktualisiert"
