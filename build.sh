#!/usr/bin/env bash
# The same as build.ps1, for Linux and Git Bash.
#   ./build.sh              tests + installable APK, copied to ./Radiators.apk
#   ./build.sh --mock       separate test app that talks to tools/mock-tado instead of tado
#   ./build.sh --install    also installs on the connected phone
#
# Uses C:\development\android-toolchain if it is there. Otherwise it needs JDK 17+ (JAVA_HOME or on the PATH),
# Gradle 8.9+ on the PATH, and the Android SDK in ANDROID_HOME (default ~/Android/Sdk).
set -euo pipefail

mock=false
install=false
for arg in "$@"; do
    case "$arg" in
        --mock) mock=true ;;
        --install) install=true ;;
        *) echo "Usage: ./build.sh [--mock] [--install]" >&2; exit 2 ;;
    esac
done

cd "$(dirname "${BASH_SOURCE[0]}")"

tc='C:/development/android-toolchain'
if [ -d "$tc" ]; then
    export JAVA_HOME="$tc/jdk-17.0.21.1+2"
    export ANDROID_HOME="$tc/sdk"
    export GRADLE_USER_HOME="$tc/gradle-home"
    gradle="$tc/gradle-8.11.1/bin/gradle"
else
    export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
    gradle=gradle
    command -v gradle >/dev/null || { echo "Gradle is not on the PATH (8.9 or newer is needed)" >&2; exit 1; }
    [ -d "$ANDROID_HOME" ] || { echo "No Android SDK in $ANDROID_HOME; set ANDROID_HOME" >&2; exit 1; }
fi

if $mock; then
    "$gradle" :app:assembleMock --console=plain
    apk=app/build/outputs/apk/mock/app-mock.apk
else
    "$gradle" :app:testDebugUnitTest :app:assembleRelease --console=plain
    cp app/build/outputs/apk/release/app-release.apk Radiators.apk
    apk=Radiators.apk
fi
echo "Built $apk"

if $install; then
    "$ANDROID_HOME/platform-tools/adb" install -r "$apk"
fi
