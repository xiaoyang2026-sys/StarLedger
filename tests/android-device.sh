#!/usr/bin/env bash
# StarLedger device tests use an isolated AVD with synthetic transactions.
set -euo pipefail
if [[ "${GITHUB_ACTIONS:-}" != true || "${RUNNER_ENVIRONMENT:-}" != github-hosted ]]; then
  echo 'Use the StarLedger Android workflow on a GitHub-hosted runner.' >&2
  exit 1
fi
: "${RUNNER_TEMP:?}" "${ANDROID_HOME:?}"
export ANDROID_AVD_HOME="$RUNNER_TEMP/ledger-avd"
build_tools_version=34.0.0
export PATH="$ANDROID_HOME/build-tools/$build_tools_version:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"
mkdir -p "$ANDROID_AVD_HOME" device-results
if [[ ! -w /dev/kvm ]]; then
  sudo chown "$(id -u)" /dev/kvm
fi
image='system-images;android-35;google_apis;x86_64'
sdkmanager "$image" 'emulator' 'platform-tools' "build-tools;$build_tools_version" >device-results/sdk.log
echo no | avdmanager create avd -n ledger_ci -k "$image" -d pixel_5
# Avoid allocating the phone profile's full data partition on small runners.
sed -i '/^disk.dataPartition.size[[:space:]]*=/d' "$ANDROID_AVD_HOME/ledger_ci.avd/config.ini"
echo 'disk.dataPartition.size=2048M' >>"$ANDROID_AVD_HOME/ledger_ci.avd/config.ini"
adb start-server
device() { adb -s emulator-5580 "$@"; }
emulator -avd ledger_ci -port 5580 -no-window -no-boot-anim -no-audio -no-snapshot \
  -no-metrics -gpu swiftshader_indirect -memory 2048 -partition-size 2048 -cores 2 -timezone UTC \
  >device-results/emulator.log 2>&1 &
emulator_pid=$!
trap 'kill "$emulator_pid" 2>/dev/null || true' EXIT
for ((i=0; i<150; i++)); do
  if [[ $(device shell getprop sys.boot_completed 2>/dev/null | tr -d '\r') == 1 ]]; then break; fi
  kill -0 "$emulator_pid" || { tail -n50 device-results/emulator.log; exit 1; }
  sleep 2
done
if [[ $(device shell getprop sys.boot_completed | tr -d '\r') != 1 ]]; then
  tail -n50 device-results/emulator.log
  echo 'Android did not finish booting within five minutes.' >&2
  exit 1
fi
[[ $(device emu avd name | sed -n '1p' | tr -d '\r') == ledger_ci ]]
device shell wm size 720x1560
device shell wm density 280
device shell input keyevent 82
for setting in window_animation_scale transition_animation_scale animator_duration_scale; do
  device shell settings put global "$setting" 0
done
device install -r -t app/build/outputs/apk/debug/app-debug.apk
device install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
status=0
device shell am instrument -w com.autoledger.wechat.test/androidx.test.runner.AndroidJUnitRunner \
  | tee device-results/instrumentation.log || status=1
grep -Eq '^OK \([0-9]+ tests?\)' device-results/instrumentation.log || status=1
device logcat -b crash -d >device-results/instrumentation-crashes.log

if [[ -n "${NEXT_VERSION:-}" ]]; then
  device uninstall com.autoledger.wechat.test
  device uninstall com.autoledger.wechat
  python3 -u tests/release-smoke.py 2>&1 | tee device-results/upgrades.log || status=1
  device logcat -b crash -d >device-results/upgrade-crashes.log
fi
exit "$status"
