#!/usr/bin/env python3
"""Real Android 10 reboot. Only for a disposable GitHub-hosted CI emulator.
Prepare both grants once, then use read-only observations after adb reboot.
No launch, instrumentation or permission repair during the post-boot check.
"""
import json
import os
import re
import subprocess
import sys
import time
from pathlib import Path

from check_binding import (COMPONENT, MAIN, PACKAGE, canonical_component,
                           parse_accessibility)

OUT = Path("ci-evidence/reboot")
REPORT = OUT.parent / "reboot.json"
LISTENER = PACKAGE + "/" + PACKAGE + ".MediaAccessService"
ACCESS = "enabled_accessibility_services"
MEDIA = "enabled_notification_listeners"
START = time.monotonic()
RESULT = {"schema": 1, "api": 29, "scope": "disposable Android 10 CI emulator",
          "status": "running", "phase": "preflight", "package": PACKAGE,
          "postBootGrantWrites": 0, "postBootAppLaunches": 0,
          "samples": {"before": [], "after": []}}
SERIAL = ""


def save():
    OUT.mkdir(parents=True, exist_ok=True)
    RESULT["elapsedSeconds"] = round(time.monotonic() - START, 2)
    tmp = REPORT.with_suffix(".tmp")
    tmp.write_text(json.dumps(RESULT, ensure_ascii=False, indent=2) + "\n")
    tmp.replace(REPORT)


def run(*args, timeout=9):
    cmd = ["adb"] + (["-s", SERIAL] if SERIAL else []) + list(args)
    proc = subprocess.run(cmd, text=True, errors="replace", timeout=timeout,
                          stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if proc.returncode:
        raise RuntimeError(f"adb {args[0]} returned {proc.returncode}: {proc.stderr.strip()[:120]}")
    return proc.stdout.strip()


def read(*args):
    if args[0] not in ("am", "settings", "getprop", "cat", "pidof", "pm", "dumpsys"):
        raise ValueError("Unexpected observation command")
    if args[0] == "am" and args[1:] != ("get-current-user",):
        raise ValueError("Only am get-current-user allowed")
    if args[0] == "settings" and "get" not in args:
        raise ValueError("Only read-only settings operations allowed")
    return run("shell", *args)


def setting(key):
    return read("settings", "--user", "0", "get", "secure", key)


def contains(raw, component):
    return any(canonical_component(x.strip()) == component for x in raw.split(":"))


def listeners(raw):
    # AOSP android-10.0.0_r1 ManagedServices.dump. Live includes a bound
    # Binder object. Allowed alone never counts as a successful connection.
    allowed = re.search(r"Allowed notification listeners:(.*?)All notification listeners", raw, re.S)
    live = re.search(r"Live notification listeners \(\d+\):(.*?)Snoozed notification listeners", raw, re.S)
    approved = any(contains(line.split(" (user:")[0], LISTENER)
                   for line in (allowed[1] if allowed else "").splitlines()
                   if "(user: 0 isPrimary: true)" in line)
    bound = any(canonical_component(component) == LISTENER for component in
                re.findall(r"ComponentInfo\{([^}]+)\}\s+\(user 0\):\s+\S+",
                           live[1] if live else ""))
    return {"recognized": bool(allowed and live), "allowed": approved, "bound": bound}


def marker():
    count = read("settings", "get", "global", "boot_count")
    boot_id = ""
    try:
        boot_id = read("cat", "/proc/sys/kernel/random/boot_id")
    except RuntimeError:
        pass  # Some builds allow the public boot counter only.
    return {"count": int(count) if count.isdecimal() else None,
            "kernelId": boot_id if re.fullmatch(r"[a-f0-9-]{36}", boot_id) else None}


def advanced(pre, post):
    if pre["count"] is not None and post["count"] is not None:
        return post["count"] > pre["count"]
    return bool(pre["kernelId"] and post["kernelId"] and pre["kernelId"] != post["kernelId"])


def prepare():
    global SERIAL
    if (os.getenv("GITHUB_ACTIONS") != "true" or os.getenv("RUNNER_ENVIRONMENT") != "github-hosted"
            or os.getenv("GITHUB_REPOSITORY", "").lower() != "gforcx/fusionapp"):
        raise RuntimeError("Requires the project's ephemeral GitHub-hosted emulator")
    SERIAL = run("get-serialno")
    if not re.fullmatch("emulator-[0-9]+", SERIAL):
        raise RuntimeError("Expected one emulator")
    if (read("getprop", "ro.build.version.sdk") != "29" or
            "1" not in (read("getprop", "ro.boot.qemu"), read("getprop", "ro.kernel.qemu")) or
            read("am", "get-current-user") != "0"):
        raise RuntimeError("Expected an Android 10 emulator with user 0")
    for package in (PACKAGE, PACKAGE+".test", "fr.roaddeck.playerfixture"):
        if not read("pm", "path", package).startswith("package:"):
            raise RuntimeError("Missing isolated test installation")
    instrumented=(OUT.parent/"instrumentation.txt").read_text()
    if "INSTRUMENTATION_CODE: -1" not in instrumented or "fr.roaddeck.launcher.SplitScreenAndroid10Test" not in instrumented:
        raise RuntimeError("Expected completed instrumentation on the isolated emulator")
    # The wrapper preserves any failing UI result independently of this check.
    RESULT["priorUiPassed"]="OK (" in instrumented and "FAILURES!!!" not in instrumented
    RESULT["fingerprint"] = read("getprop", "ro.build.fingerprint")
    RESULT["beforeBoot"] = marker()
    if not any(x is not None for x in RESULT["beforeBoot"].values()):
        raise RuntimeError("Unable to identify original boot")
    RESULT["phase"] = "prepareFixture"
    save()
    # AndroidJUnitRunner stops the target on exit. Open a normal activity
    # before building a clean, independent baseline without UiAutomation.
    run("shell", "am", "start", "-W", "-n", MAIN, "--ez", "skipWazeAuto", "true", timeout=35)
    prior = [p for p in setting(ACCESS).split(":") if p and p != "null"]
    if any(not canonical_component(p) for p in prior):
        raise RuntimeError("Unexpected service setting format")
    others = [p for p in prior if canonical_component(p) != COMPONENT]
    RESULT["baselineResetBeforeReboot"] = len(others) != len(prior)
    if len(others) != len(prior):
        # Clear only our stale instrumentation binding, preserving all others.
        if others:
            run("shell", "settings", "--user", "0", "put", "secure", ACCESS, ":".join(others))
        else:
            run("shell", "settings", "--user", "0", "delete", "secure", ACCESS)
        time.sleep(1.0)
    run("shell", "settings", "--user", "0", "put", "secure", ACCESS, ":".join(others+[COMPONENT]))
    run("shell", "settings", "--user", "0", "put", "secure", "accessibility_enabled", "1")
    run("shell", "cmd", "notification", "allow_listener", LISTENER, "0")


def sample(stage):
    a11y = read("dumpsys", "accessibility")
    acc = parse_accessibility(a11y)
    notification = read("dumpsys", "notification", "--package", PACKAGE)
    listener = listeners(notification)
    secure_grant = contains(setting(MEDIA), LISTENER)
    grant = contains(setting(ACCESS), COMPONENT)
    pid = read("pidof", PACKAGE)
    # Keep only the relevant Android management sections, no notification payloads.
    (OUT / (stage+"-binding.json")).write_text(json.dumps(
        {"accessibility": acc, "notificationListener": listener}, ensure_ascii=False, indent=2))
    state = {"accessibilityGranted": grant, "accessibilityConnected": acc["healthy"],
             "listenerApproved": listener["allowed"], "listenerSecureEntry": secure_grant,
             "listenerConnected": listener["bound"], "process": pid,
             "accessibilityPending": acc["binding"], "listenerFormat": listener["recognized"]}
    state["passed"] = bool(grant and acc["healthy"] and listener["recognized"] and
                           listener["allowed"] and listener["bound"] and pid.isdecimal())
    return state


def observe(stage, seconds):
    end = time.monotonic()+seconds
    previous = None
    RESULT["phase"] = stage
    while time.monotonic() < end:
        try:
            state = sample(stage)
        except (RuntimeError, subprocess.TimeoutExpired) as exc:
            state = {"passed": False, "reason": str(exc)[:155]}
        state["elapsedSeconds"] = round(time.monotonic()-START, 2)
        RESULT["samples"][stage].append(state)
        save()
        if state["passed"]:
            if previous == state["process"]:
                RESULT[stage] = state
                save()
                return
            previous = state["process"]
        else:
            previous = None
        time.sleep(2)
    raise RuntimeError(f"Could not verify both grants and stable service connections {stage} reboot")


def reboot():
    RESULT["phase"] = "reboot"
    save()
    try:
        run("reboot", timeout=16)
    except (RuntimeError, subprocess.TimeoutExpired) as exc:
        # ADB can close transport during a successful reboot. Still require
        # an independently changed Android boot counter or kernel ID.
        RESULT["rebootCommandError"] = str(exc)[:160]
        save()
    end = time.monotonic()+185
    while time.monotonic() < end:
        time.sleep(3)
        try:
            if read("getprop", "sys.boot_completed") != "1":
                continue
            post = marker()
            if not advanced(RESULT["beforeBoot"], post):
                continue
            if (read("am", "get-current-user") == "0" and
                    read("getprop", "ro.build.fingerprint") == RESULT["fingerprint"]):
                RESULT["afterBoot"] = post
                RESULT["rebootConfirmed"] = True
                save()
                return
        except (RuntimeError, subprocess.TimeoutExpired):
            pass
    raise RuntimeError("Emulator did not confirm a new completed boot")


def main():
    save()
    try:
        prepare()
        observe("before", 45)
        reboot()
        observe("after", 75)
        RESULT.update(status="passed", phase="complete")
    except Exception as exc:
        RESULT.update(status="failed", error=str(exc)[:225])
    finally:
        save()
        print(json.dumps({k: RESULT.get(k) for k in ("status", "phase", "before", "after",
                                                      "rebootConfirmed", "error")}), flush=True)
    return 0 if RESULT["status"] == "passed" else 1


if __name__ == "__main__":
    sys.exit(main())
