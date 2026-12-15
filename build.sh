#!/bin/bash
set -eu
cd "$(dirname "$0")"
export ANDROID_HOME=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
: "${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK directory}"
export ANDROID_NDK_HOME=${ANDROID_NDK_HOME:-"$ANDROID_HOME/ndk/28.2.13676358"}
(cd native && cargo ndk -t arm64-v8a -t x86_64 --platform 34 -o ../app/src/main/jniLibs build --locked --release)
bash studio/prepare.sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
