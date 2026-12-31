#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
case "${1:?API level required}" in
  29)
    python3 tools/wait_emulator_ready.py --output ci-evidence/emulator-ready.json
    # Retain independent reboot evidence even on a failed UI assertion.
    ui_status=0
    bash tools/run_emulator_test.sh || ui_status=$?
    # Previous evidence is already pulled by the instrumentation EXIT trap.
    if [[ "${GITHUB_ACTIONS:-}" == "true" ]]; then
      python3 -B tools/check_reboot.py
    fi
    exit "$ui_status"
    ;;
  36)
    adb shell wm size 720x1280
    adb shell wm density 240
    adb shell input keyevent 82
    # Let first-boot system work settle without launching RoadDeck or WebView.
    # Failure stops preparation before installation; the ANR checks remain strict.
    python3 tools/wait_emulator_ready.py --output ci-evidence/emulator-ready.json
    adb install -r app/build/outputs/apk/debug/app-debug.apk
    python3 tools/check_binding.py --output service-evidence
    ;;
  *) exit 2 ;;
esac
