#!/usr/bin/env bash
# Führt die CLI auf dem angeschlossenen Handy als App-Benutzer aus (nur zum Entwickeln).
# Die App muss im Vordergrund sein, sonst sperrt Android das Netz.
set -euo pipefail
L=$(adb shell pm dump app.handelsbot | grep -m1 'legacyNativeLibraryDir' | sed 's/^[^=]*=//' | tr -d '\r')/arm64
args=$(printf "%q " "$@")
adb shell "run-as app.handelsbot sh -c 'cd files && export HOME=\$PWD TERM=dumb; $L/libsc.so $args'"
