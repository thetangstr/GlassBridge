"""Host-only mocks: these tests never connect to an Android device."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]


class WifiAdbTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.work = Path(self.temp.name)
        self.log = self.work / 'calls'
        self.mock = self.work / 'adb'
        self.mock.write_text('''#!/usr/bin/env python3
import os, sys
from pathlib import Path
args=sys.argv[1:]
payload=sys.stdin.read() if args[-2:]==['sh','-s'] else ''
with open(os.environ['MOCK_LOG'],'a') as f: f.write(repr(args)+' '+repr(payload)+'\\n')
if args[-1:] == ['get-state']: print('device')
if args[-2:] == ['getprop','ro.product.model']: print(os.environ.get('MOCK_MODEL','RG-glasses'))
if args[-2:] == ['getprop','ro.adb.secure']: print(os.environ.get('MOCK_SECURE','1'))
if args[-2:] == ['getprop','persist.adb.tcp.port']: print('5555')
if args[-2:] == ['getprop','ro.serialno']:
    print('WRONG_DEVICE' if args[:2]==['-s','192.0.2.10:5555'] and os.environ.get('MOCK_WRONG_ID')=='1' else 'TEST_HARDWARE_ID')
if 'nohup /system/bin/sh' in payload and os.environ.get('MOCK_STALE_PID')=='1':
    # Simulate the remote verification refusing a stale PID file.
    sys.exit(1)

if args[-5:] == ['ip','-4','addr','show','wlan0']: print('    inet 192.0.2.10/24 scope global wlan0')
''')
        self.mock.chmod(0o755)
        self.env = dict(os.environ, GLASSBRIDGE_ADB=str(self.mock), MOCK_LOG=str(self.log))

    def run_host(self, *args):
        result = subprocess.run(['bash', str(ROOT / 'scripts/wifi-adb.sh'), *args],
                                env=self.env, capture_output=True, text=True, timeout=5)
        calls = self.log.read_text() if self.log.exists() else ''
        return result, calls

    def test_enable_has_explicit_debug_flag_and_no_persistence_default(self):
        result, calls = self.run_host('enable', 'TEST_SERIAL')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("'settings', 'put', 'global', 'glassbridge_keep_debug_wifi', '1'", calls)
        self.assertNotIn("'setprop'", calls)
        self.assertNotIn('enabled_accessibility_services', calls)
        self.assertNotIn('ro.adb.secure\', \'0', calls)
        self.assertIn('adb connect 192.0.2.10:5555', result.stdout)

    def test_keeper_starts_after_restart_on_verified_wireless_route(self):
        result, calls = self.run_host('enable', 'TEST_SERIAL')
        self.assertEqual(result.returncode, 0, result.stderr)
        rows = calls.splitlines()
        restart = next(i for i, row in enumerate(rows) if "'tcpip', '5555'" in row)
        connect = next(i for i, row in enumerate(rows) if "['connect', '192.0.2.10:5555']" in row)
        launch = next(i for i, row in enumerate(rows) if 'nohup /system/bin/sh' in row)
        self.assertLess(restart, connect)
        self.assertLess(connect, launch)
        self.assertIn("'-s', '192.0.2.10:5555'", rows[launch])
        self.assertIn('cmdline', rows[launch])
        self.assertIn('kill -0', rows[launch])
        self.assertNotIn("'tcpip'", '\n'.join(rows[launch + 1:]))

    def test_reconnected_identity_mismatch_never_starts_keeper(self):
        self.env['MOCK_WRONG_ID'] = '1'
        result, calls = self.run_host('enable', 'TEST_SERIAL')
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn('nohup /system/bin/sh', calls)
        self.assertNotIn("'settings', 'put'", calls)

    def test_stale_pid_does_not_report_success(self):
        self.env['MOCK_STALE_PID'] = '1'
        result, calls = self.run_host('enable', 'TEST_SERIAL')
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn('Configured optional Wi-Fi ADB debugging', result.stdout)
        self.assertIn('cmdline', calls)

    def test_persistent_port_requires_explicit_option(self):
        result, calls = self.run_host('enable', 'TEST_SERIAL', '--persist-port')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("'setprop', 'persist.adb.tcp.port', '5555'", calls)

    def test_unexpected_model_refuses_mutation(self):
        self.env['MOCK_MODEL'] = 'Other device'
        result, calls = self.run_host('enable', 'TEST_SERIAL')
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn("'settings'", calls)
        self.assertNotIn("'svc'", calls)

    def test_insecure_adb_refuses_enable(self):
        self.env['MOCK_SECURE'] = '0'
        result, calls = self.run_host('enable', 'TEST_SERIAL')
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn("'settings'", calls)
        self.assertNotIn("'tcpip'", calls)

    def test_stop_releases_flag_without_turning_radio_off(self):
        result, calls = self.run_host('stop', 'TEST_SERIAL')
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("'settings', 'put', 'global', 'glassbridge_keep_debug_wifi', '0'", calls)
        self.assertNotIn("'svc'", calls)
        self.assertNotIn('kill -9', calls)
        self.assertNotIn('kill "$GB_PID"', calls)

    def test_keeper_reenables_only_when_flag_enabled_and_wifi_off(self):
        for flag, wifi, expected in [('0', '0', False), ('1', '1', False), ('1', '0', True)]:
            with self.subTest(flag=flag, wifi=wifi):
                directory = self.work / ('keeper' + flag + wifi)
                directory.mkdir()
                (directory / 'enabled').touch()
                binary = directory / 'bin'
                binary.mkdir()
                settings = binary / 'settings'
                settings.write_text('#!/bin/sh\ncase "$3" in wifi_on) echo "$MOCK_WIFI";; *) echo "$MOCK_FLAG";; esac\n')
                svc = binary / 'svc'
                svc.write_text('#!/bin/sh\necho "$*" >> "$MOCK_SVC_LOG"\n')
                sleep = binary / 'sleep'
                sleep.write_text('#!/bin/sh\nrm -f "$GLASSBRIDGE_ADB_DIR/enabled"\n')
                for executable in [settings, svc, sleep]: executable.chmod(0o755)
                env = dict(os.environ, PATH=str(binary) + os.pathsep + os.environ['PATH'],
                           GLASSBRIDGE_ADB_DIR=str(directory), MOCK_FLAG=flag, MOCK_WIFI=wifi,
                           MOCK_SVC_LOG=str(directory / 'svc.log'))
                result = subprocess.run(['sh', str(ROOT / 'scripts/device/wifi-adb-keepalive.sh')],
                                        env=env, capture_output=True, text=True, timeout=5)
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertEqual((directory / 'svc.log').exists(), expected)
                self.assertFalse((directory / 'pid').exists())
                self.assertFalse((directory / 'keeper.lock').exists())


if __name__ == '__main__':
    unittest.main()
