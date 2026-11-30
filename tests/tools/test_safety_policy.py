"""Regression fixtures for dangerous test-harness configurations, not production logic."""
import importlib.util
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("scenario_safety", Path(__file__).with_name("check-test-safety.py"))
SAFETY = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(SAFETY)


class HarnessSafetyRegression(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.driver = (ROOT / "tests/android/AndroidManifest.xml").read_text()
        cls.overlay = (ROOT / "tests/target-manifest.xml").read_text()
        cls.production = (ROOT / "phone-app/AndroidManifest.xml").read_text()
        cls.source = (ROOT / "tests/android/src/com/kailor/rokidgemini/qa/FlowScenarioInstrumentation.java").read_text()

    def validate(self, **changes):
        values = dict(driver=self.driver, overlay=self.overlay, production=self.production, source=self.source)
        values.update(changes)
        return SAFETY.validate(**values)

    def test_current_layout_is_safe(self):
        self.assertEqual([], self.validate())

    def test_old_target_process_instrumentation_is_rejected(self):
        self.assertTrue(self.validate(driver=self.driver.replace('android:targetPackage="com.kailor.rokidgemini.qa"', 'android:targetPackage="com.kailor.rokidgemini.phone"')))

    def test_old_accessibility_rebind_write_is_rejected(self):
        self.assertTrue(self.validate(source=self.source + '\n// settings put secure enabled_accessibility_services'))

    def test_unprotected_bridge_is_rejected(self):
        self.assertTrue(self.validate(overlay=self.overlay.replace('android:protectionLevel="signature"', 'android:protectionLevel="normal"')))

    def test_test_bridge_in_production_is_rejected(self):
        self.assertTrue(self.validate(production=self.production + '<!-- DeviceTestBridgeService -->'))


if __name__ == "__main__":
    unittest.main()
