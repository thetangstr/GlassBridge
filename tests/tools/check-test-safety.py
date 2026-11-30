#!/usr/bin/env python3
"""Fail closed on the test-harness regressions that previously affected the helper."""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
A = "{http://schemas.android.com/apk/res/android}"


def validate(driver, overlay, production, source):
    errors = []
    driver_root = ET.fromstring(driver)
    package = driver_root.get("package")
    instrumentation = driver_root.find("instrumentation")
    if instrumentation is None or instrumentation.get(A + "targetPackage") != package:
        errors.append("Scenario instrumentation must target its own driver package, never the accessibility app")
    for expression in (r"settings\s+put\b", r"Settings\.(?:Secure|Global|System)\.put", r"WRITE_SECURE_SETTINGS", r"force-stop"):
        if re.search(expression, source):
            errors.append("Driver contains prohibited global-setting writes or process force-stop commands")
            break
    overlay_root = ET.fromstring(overlay)
    permission = overlay_root.find("permission")
    service = overlay_root.find("application/service")
    if permission is None or permission.get(A + "protectionLevel") != "signature":
        errors.append("Test bridge permission must require the same signing certificate")
    if service is None or permission is None or service.get(A + "permission") != permission.get(A + "name"):
        errors.append("Test bridge must enforce its signature permission")
    if "DeviceTestBridgeService" in production or "SCENARIO_TEST" in production:
        errors.append("Production manifest must not include the scenario bridge or its control permission")
    for label, manifest in (("driver", driver_root), ("scenario target", overlay_root)):
        app = manifest.find("application")
        if app is None or app.get(A + "testOnly") != "true":
            errors.append(f"{label} APK must be marked testOnly")
    return errors


def main():
    errors = validate(
        (ROOT / "tests/android/AndroidManifest.xml").read_text(),
        (ROOT / "tests/target-manifest.xml").read_text(),
        (ROOT / "phone-app/AndroidManifest.xml").read_text(),
        (ROOT / "tests/android/src/com/kailor/rokidgemini/qa/FlowScenarioInstrumentation.java").read_text(),
    )
    if errors:
        for error in errors:
            print("FAIL " + error, file=sys.stderr)
        return 1
    print("PASS independent test process, read-only settings policy, signature bridge, production isolation, test-only APKs")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
