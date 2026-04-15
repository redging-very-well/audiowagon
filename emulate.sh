#!/bin/bash
set -e

export ANDROID_HOME=$HOME/Library/Android/sdk

echo "==> Building debug APK..."
./gradlew assembleDebug

echo "==> Starting emulator (Automotive_Portrait)..."
$ANDROID_HOME/emulator/emulator -avd Automotive_Portrait &
EMU_PID=$!

echo "==> Waiting for device to boot..."
$ANDROID_HOME/platform-tools/adb wait-for-device
$ANDROID_HOME/platform-tools/adb shell 'while [[ -z $(getprop sys.boot_completed) ]]; do sleep 1; done'

echo "==> Installing APK..."
$ANDROID_HOME/platform-tools/adb install -r automotive/build/outputs/apk/debug/automotive-debug.apk

echo "==> Done! Emulator PID: $EMU_PID"