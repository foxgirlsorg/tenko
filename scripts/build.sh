#!/usr/bin/env bash
# scripts/build.sh release [abi]  -> app/build/outputs/apk/release/app-release-unsigned.apk (without a signature)
# scripts/build.sh test           -> unit tests; the ones against a server need the container kissa-test
set -euo pipefail
cd "$(dirname "$0")/.."
[ -f .tools/env.sh ] && . .tools/env.sh
case "${1:-release}" in
  test) ./gradlew :app:testDebugUnitTest --console=plain ;;
  quick) ./gradlew :app:assembleRelease :app:assembleReleaseAndroidTest -Pquick -Pabi="${2:-x86_64}" --console=plain ;;
  *) ./gradlew :app:assembleRelease -Pabi="${2:-arm64-v8a}" --console=plain ;;
esac
