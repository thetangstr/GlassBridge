#!/usr/bin/env python3
"""Run local GlassBridge scenarios without restarting the phone helper or changing settings."""
import argparse
import hashlib
import json
import re
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
QA_PACKAGE = "com.kailor.rokidgemini.qa"
COMPONENT = QA_PACKAGE + "/" + QA_PACKAGE + ".FlowScenarioInstrumentation"
SCOPES = {
    "recognizer": "Isolated real on-device decoder with injected synthetic PCM; no camera request or Gemini cloud call.",
    "probe": "Worn hardware + signed-in Gemini required. Starts one real photo and checks actual concurrent native/companion microphones.",
    "suite": "Real camera/Gemini handoffs, Home/Settings/screen-off, injected speech, cancellation, replacement, duplicates and transport reconnect.",
}


def checked(command, **kwargs):
    return subprocess.run(command, check=True, **kwargs)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="Explicit Pixel ADB serial/address; no personal device address is stored in the repository")
    parser.add_argument("--mode", choices=SCOPES, default="recognizer")
    parser.add_argument("--build", action="store_true", help="Build the scenario target and independent driver using installed Android SDK tools")
    parser.add_argument("--install", action="store_true", help="Explicitly replace local dev target with test-only flavor and install same-signed driver")
    parser.add_argument("--capture-screenshots", action="store_true", help="Opt in to local failure screenshots, which can contain private screen content")
    parser.add_argument("--timeout", type=int, default=720)
    parser.add_argument("--report-dir", type=Path)
    args = parser.parse_args()
    if args.timeout < 15:
        parser.error("--timeout must be at least 15 seconds")
    checked([sys.executable, str(ROOT / "tests/tools/check-test-safety.py")])
    if args.build:
        checked([str(ROOT / "tests/build-scenario-target.sh")])
        checked([str(ROOT / "tests/build-tests.sh")])
    adb = ["adb", "-s", args.serial]
    connected = checked(adb + ["get-state"], capture_output=True, text=True).stdout.strip()
    if connected != "device":
        raise SystemExit("Explicit target is not online and authorized")
    if args.install:
        for artifact in ("rokid-gemini-phone-scenario.apk", "rokid-flow-tests.apk"):
            path = ROOT / "dist" / artifact
            if not path.is_file():
                parser.error(f"Missing {artifact}; run with --build first")
            checked(adb + ["install", "-t", "-r", str(path)])
    report_dir = args.report_dir or ROOT / "tests/results" / time.strftime("%Y%m%d-%H%M%S")
    report_dir.mkdir(parents=True, exist_ok=True)

    def accessibility():
        return checked(adb + ["shell", "settings", "get", "secure", "enabled_accessibility_services"], capture_output=True, text=True).stdout.strip()

    baseline = accessibility()
    print("Scope:", SCOPES[args.mode], flush=True)
    print("The runner never writes global settings, revokes permissions, enters credentials, or places calls.", flush=True)
    command = adb + ["shell", "am", "instrument", "-w", "-r", "-e", "mode", args.mode]
    if args.capture_screenshots:
        command += ["-e", "captureScreenshots", "true"]
    command += [COMPONENT]
    process = subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, errors="replace")
    timed_out = False
    try:
        output, _ = process.communicate(timeout=args.timeout)
    except subprocess.TimeoutExpired:
        timed_out = True
        # Stop only this independently owned QA package. Never force-stop the helper/app under test.
        subprocess.run(adb + ["shell", "am", "force-stop", QA_PACKAGE], capture_output=True, timeout=10)
        process.terminate()
        output, _ = process.communicate(timeout=10)
    print(output, end="")
    (report_dir / "instrumentation.txt").write_text(output)
    after = accessibility()
    metadata = {
        "mode": args.mode,
        "scope": SCOPES[args.mode],
        "timed_out": timed_out,
        "accessibility_unchanged": baseline == after,
        "accessibility_baseline_sha256": hashlib.sha256(baseline.encode()).hexdigest(),
        "accessibility_after_sha256": hashlib.sha256(after.encode()).hexdigest(),
        "test_target": "scenario variant; never the production release APK",
    }
    (report_dir / "host-checks.json").write_text(json.dumps(metadata, indent=2) + "\n")
    if baseline != after:
        print("FAIL: enabled accessibility services changed. No automated repair was attempted.", file=sys.stderr)
        return 1
    if timed_out:
        print("INCOMPLETE: scenario driver exceeded host timeout; only the QA process was stopped.", file=sys.stderr)
        return 2
    paths = re.findall(r"Report: ([^\r\n]+/report\.json)", output)
    if not paths:
        print("INCOMPLETE: no scenario report returned. Check signing/test-variant installation and instrumentation output.", file=sys.stderr)
        return 2
    device_path = paths[-1].strip()
    allowed = (f"/storage/emulated/0/Android/data/{QA_PACKAGE}/files/scenario-tests/", f"/sdcard/Android/data/{QA_PACKAGE}/files/scenario-tests/")
    if not device_path.startswith(allowed) or ".." in device_path:
        raise SystemExit("Refusing unexpected device report path")
    local_report = report_dir / "report.json"
    checked(adb + ["pull", device_path, str(local_report)])
    report = json.loads(local_report.read_text())
    if args.capture_screenshots:
        checked(adb + ["pull", str(Path(device_path).parent), str(report_dir / "device")])
    print("Saved local report:", local_report)
    if report.get("failed", 0):
        return 1
    return 2 if report.get("blocked", 0) else 0


if __name__ == "__main__":
    raise SystemExit(main())
