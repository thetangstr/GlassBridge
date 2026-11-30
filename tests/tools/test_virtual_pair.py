import importlib.util
from pathlib import Path
import socket
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import Mock


spec = importlib.util.spec_from_file_location(
    'virtual_pair', Path(__file__).resolve().parents[1] / 'virtual_pair.py',
)
virtual_pair = importlib.util.module_from_spec(spec)
spec.loader.exec_module(virtual_pair)


class VirtualDeviceSafetyTests(unittest.TestCase):
    def device(self, console_name):
        device = virtual_pair.VirtualDevice(Path('adb'), 'phone', 5574, 'GlassBridge-test-phone')
        device.process = Mock()
        device.process.poll.return_value = None
        device.query = Mock(return_value=console_name + '\r\nOK\r\n')
        return device

    def test_refuses_a_different_emulator(self):
        device = self.device('SomeOtherAvd')
        with self.assertRaises(virtual_pair.SmokeFailure):
            device.adb('install', 'phone.apk')
        device.query.assert_called_once_with('emu', 'avd', 'name')

    def test_issues_command_only_after_console_identity_check(self):
        device = self.device('GlassBridge-test-phone')
        device.adb('shell', 'input', 'keyevent', '4')
        self.assertEqual(
            [call.args for call in device.query.call_args_list],
            [('emu', 'avd', 'name'), ('shell', 'input', 'keyevent', '4')],
        )

    def test_refuses_commands_after_owned_process_exits(self):
        device = self.device('GlassBridge-test-phone')
        device.process.poll.return_value = 1
        with self.assertRaises(virtual_pair.SmokeFailure):
            device.adb('install', 'phone.apk')
        device.query.assert_not_called()

    def test_does_not_read_stale_xml_after_failed_ui_dump(self):
        device = self.device('GlassBridge-test-phone')
        device.adb = Mock(return_value='ERROR: could not get idle state.')
        with TemporaryDirectory() as folder:
            self.assertEqual(device.nodes(Path(folder), 'pairing'), [])
        device.adb.assert_called_once_with('shell', 'uiautomator', 'dump',
                                           '/data/local/tmp/glassbridge-pairing.xml')

    def test_refuses_a_live_console_port(self):
        with socket.socket() as listener:
            listener.bind(('127.0.0.1', 0))
            listener.listen()
            with self.assertRaisesRegex(virtual_pair.SmokeFailure, 'Port .* is in use'):
                virtual_pair.require_console_ports(listener.getsockname()[1])


class CaptureEvidenceTests(unittest.TestCase):
    def test_requires_matching_new_id_camera_close_and_prepared_jpeg(self):
        phone = ('Snapshot requested, session 1, capture 100\n'
                 'Prepared fresh glasses snapshot (7102 bytes), session 1\n'
                 'Snapshot requested, session 2, capture 200\n'
                 'Prepared fresh glasses snapshot (8102 bytes), session 2\n')
        glasses = ('Capture requested id=100\nSnapshot captured; camera closed between requests\n'
                   'Capture requested id=200\nSnapshot captured; camera closed between requests\n')
        self.assertEqual(virtual_pair.completed_capture_ids(phone, glasses), [100, 200])
        self.assertEqual(virtual_pair.completed_capture_ids(phone, glasses.replace('id=200', 'id=999')), [100])
        self.assertEqual(virtual_pair.completed_capture_ids(phone, glasses.rsplit('\n', 2)[0]), [100])
        self.assertEqual(virtual_pair.completed_capture_ids(phone.replace('(8102 bytes)', '(0 bytes)'), glasses), [100])

    def test_camera_closure_after_other_capture_cannot_finalize_earlier_request(self):
        phone = ('Snapshot requested, session 1, capture 100\n'
                 'Prepared fresh glasses snapshot (7102 bytes), session 1\n')
        glasses = ('Capture requested id=100\nCapture requested id=200\n'
                   'Snapshot captured; camera closed between requests\n')
        self.assertEqual(virtual_pair.completed_capture_ids(phone, glasses), [])
