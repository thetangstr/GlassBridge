#!/usr/bin/env python3
"""Run the GlassBridge Bluetooth and camera smoke test on two fresh Android AVDs."""

import argparse
from concurrent.futures import ThreadPoolExecutor
import os
from pathlib import Path
import platform
import re
import socket
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parents[1]
PHONE = 'com.kailor.rokidgemini.phone/.MainActivity'
GLASSES = 'com.kailor.rokidgemini.glasses/.LiveSessionActivity'
IMAGE = 'system-images;android-34;google_apis;arm64-v8a'
PAIRING = 'android.settings.BLUETOOTH_PAIRING_SETTINGS'


class SmokeFailure(RuntimeError):
    pass


def command(*args, timeout=45, **options):
    result = subprocess.run(
        args, text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=timeout, **options,
    )
    if result.returncode:
        raise SmokeFailure(f'{" ".join(map(str, args))} failed: {result.stdout.strip()}')
    return result.stdout


def wait_for(label, timeout, probe):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        value = probe()
        if value:
            return value
        time.sleep(0.7)
    raise SmokeFailure(f'Timed out waiting for {label}')


def require_console_ports(phone_port):
    for port in range(phone_port, phone_port + 4):
        # Probe listeners rather than binding, so sockets in TIME_WAIT after a
        # successful run do not prevent an immediate rerun.
        try:
            with socket.create_connection(('127.0.0.1', port), timeout=1):
                raise SmokeFailure(f'Port {port} is in use. Choose a different --console-port.')
        except ConnectionRefusedError:
            continue


class VirtualDevice:
    def __init__(self, adb, role, port, name):
        self.adb_path = adb
        self.role = role
        self.port = port
        self.name = name
        self.process = None

    def query(self, *args):
        return command(self.adb_path, '-H', '127.0.0.1', '-P', '5037',
                       '-s', f'emulator-{self.port}', *args, timeout=32)

    def adb(self, *args):
        if self.process is None or self.process.poll() is not None:
            raise SmokeFailure(f'The {self.role} emulator process is not running')
        names = self.query('emu', 'avd', 'name').splitlines()
        if names != [self.name, 'OK']:
            raise SmokeFailure(f'Refusing to operate on {self.role}: expected AVD {self.name}, got {names!r}')
        return self.query(*args)

    def create(self, avdmanager, avd_home, env):
        command(avdmanager, 'create', 'avd', '-n', self.name, '-k', IMAGE, '-d', 'pixel_7',
                '-p', avd_home / f'{self.name}.avd', input='no\n', env=env, timeout=75)

    def start(self, emulator, env, logs):
        with (logs / f'{self.role}-emulator.log').open('w') as output:
            self.process = subprocess.Popen([
                emulator, '-avd', self.name, '-port', str(self.port), '-cores', '2',
                '-no-window', '-no-snapshot', '-no-boot-anim', '-no-audio',
                '-gpu', 'swiftshader_indirect', '-camera-back', 'emulated', '-camera-front', 'none',
            ], env=env, stdin=subprocess.DEVNULL, stdout=output, stderr=subprocess.STDOUT)

    def wait_for_boot(self):
        def launched():
            if self.process.poll() is not None:
                raise SmokeFailure(f'The {self.role} emulator exited during boot')
            try:
                return self.query('get-state').strip() == 'device'
            except (SmokeFailure, subprocess.TimeoutExpired):
                return False

        wait_for(f'{self.role} ADB connection', 120, launched)
        wait_for(f'{self.role} Android boot', 240,
                 lambda: self.adb('shell', 'getprop', 'sys.boot_completed').strip() == '1')
        if self.adb('shell', 'getprop', 'ro.build.version.sdk').strip() != '34':
            raise SmokeFailure(f'Expected Android API 34 on {self.role}')
        wait_for(f'{self.role} launcher', 90,
                 lambda: re.search(r'topResumedActivity=.*(?:LauncherActivity|Launcher})',
                                   self.adb('shell', 'dumpsys', 'activity', 'activities')))

    def close(self):
        if self.process is None or self.process.poll() is not None:
            return
        try:
            self.adb('emu', 'kill')
            self.process.wait(timeout=12)
        except (SmokeFailure, subprocess.TimeoutExpired):
            self.process.kill()
            self.process.wait(timeout=10)

    def nodes(self, logs, label):
        remote = '/data/local/tmp/glassbridge-pairing.xml'
        result = self.adb('shell', 'uiautomator', 'dump', remote)
        if f'dumped to: {remote}' not in result:
            (logs / f'{self.role}-{label}-dump.txt').write_text(result, encoding='utf-8')
            return []
        xml = self.adb('shell', 'cat', remote)
        (logs / f'{self.role}-{label}.xml').write_text(xml, encoding='utf-8')
        return list(ET.fromstring(xml).iter('node'))

    def tap(self, node):
        coordinates = re.findall(r'\d+', node.get('bounds', ''))
        if len(coordinates) != 4:
            raise SmokeFailure(f'Missing button bounds on {self.role}')
        left, top, right, bottom = map(int, coordinates)
        if left >= right or top >= bottom:
            raise SmokeFailure(f'Invalid button bounds on {self.role}')
        self.adb('shell', 'input', 'tap', str((left + right) // 2), str((top + bottom) // 2))


def wait_for_node(device, logs, label, text, resource_id, timeout):
    def find():
        nodes = device.nodes(logs, label)
        for node in nodes:
            if node.get('resource-id') == 'android:id/aerr_wait':
                device.tap(node)
                return None
        matches = [node for node in nodes
                   if node.get('text') == text and node.get('resource-id') == resource_id]
        if len(matches) > 1:
            raise SmokeFailure(f'Ambiguous {label} on {device.role}')
        return matches or None

    return wait_for(f'{device.role} {label}', timeout, find)[0]


def pair_devices(phone, glasses, logs):
    for device in (phone, glasses):
        device.adb('shell', 'am', 'start', '-W', '-a', PAIRING)
    peer = glasses.adb('shell', 'getprop', 'ro.product.model').strip()
    phone.tap(wait_for_node(phone, logs, 'peer-discovery', peer, 'android:id/title', 40))

    def confirm(device):
        device.tap(wait_for_node(device, logs, 'pair-confirmation', 'Pair', 'android:id/button1', 18))

    with ThreadPoolExecutor(max_workers=2) as pool:
        list(pool.map(confirm, (phone, glasses)))

    def bonded(device):
        def read():
            state = device.adb('shell', 'dumpsys', 'bluetooth_manager')
            (logs / f'{device.role}-bond.txt').write_text(state, encoding='utf-8')
            return 'BOND_STATE_BONDED' in state
        wait_for(f'{device.role} Bluetooth bond', 18, read)

    with ThreadPoolExecutor(max_workers=2) as pool:
        list(pool.map(bonded, (phone, glasses)))


def completed_capture_ids(phone_log, glasses_log):
    requests = dict(re.findall(r'Snapshot requested, session (\d+), capture (\d+)', phone_log))
    prepared = re.findall(r'Prepared fresh glasses snapshot \(([1-9]\d*) bytes\), session (\d+)', phone_log)
    closed = set()
    current = None
    for line in glasses_log.splitlines():
        request = re.search(r'Capture requested id=(\d+)', line)
        if request:
            current = request[1]
        elif 'camera closed between requests' in line and current is not None:
            closed.add(current)
            current = None
    return list(dict.fromkeys(int(requests[session]) for _, session in prepared
                              if requests.get(session) in closed))


def test_transport(phone, glasses, logs):
    def read():
        incoming = phone.adb('logcat', '-d', '-s', 'GeminiBridgeService')
        outgoing = glasses.adb('logcat', '-d', '-s', 'PhoneTransport', 'LiveSessionActivity', 'HeadlessCamera')
        (logs / 'phone-transport.txt').write_text(incoming, encoding='utf-8')
        (logs / 'glasses-transport.txt').write_text(outgoing, encoding='utf-8')
        return incoming, outgoing

    def captures(count, links, losses=None):
        incoming, outgoing = read()
        if losses is not None and incoming.count('Glasses disconnected (BT SPP') != losses:
            raise SmokeFailure('The Bluetooth link dropped during the launcher capture check')
        ids = completed_capture_ids(incoming, outgoing)
        return ids if (len(ids) >= count and incoming.count('BT SPP connected:') >= links
                       and ' ACK rtt=' in outgoing) else None

    phone.adb('shell', 'am', 'start', '-W', '-n', PHONE)
    glasses.adb('shell', 'am', 'start', '-W', '-n', GLASSES)
    wait_for('first acknowledged Camera2 snapshot', 50, lambda: captures(1, 1, losses=0))
    time.sleep(1.6)  # The glasses app debounces consecutive triggers for 1.5 seconds.
    before_phone, before_glasses = read()
    first = completed_capture_ids(before_phone, before_glasses)
    if len(first) != 1:
        raise SmokeFailure('Expected one completed capture before the second launcher request')
    glasses.adb('shell', 'am', 'start', '-W', '-n', GLASSES)
    second = wait_for('second matching capture ID', 35, lambda: captures(2, 1, losses=0))
    if len(second) != 2 or second[:1] != first:
        raise SmokeFailure('The second launcher request did not complete exactly one new capture')
    print('PASS two fresh Camera2 snapshots over Bluetooth RFCOMM', flush=True)

    before_phone, _ = read()
    losses = before_phone.count('Glasses disconnected (BT SPP')
    phone.adb('shell', 'svc', 'bluetooth', 'disable')
    try:
        wait_for('Bluetooth link loss', 22,
                 lambda: read()[0].count('Glasses disconnected (BT SPP') > losses)
    finally:
        try:
            before_phone, before_glasses = read()
        finally:
            phone.adb('shell', 'svc', 'bluetooth', 'enable')
    before_ids = completed_capture_ids(before_phone, before_glasses)
    links = before_phone.count('BT SPP connected:')

    def recovered():
        ids = captures(len(before_ids) + 1, links + 1)
        return ids and not set(ids).issubset(before_ids)

    wait_for('new frame after automatic Bluetooth reconnect', 55, recovered)
    print('PASS automatic Bluetooth reconnect and fresh capture', flush=True)


def test_call(phone, logs):
    def current(label):
        dump = phone.adb('shell', 'dumpsys', 'telecom')
        (logs / f'phone-call-{label}.txt').write_text(dump, encoding='utf-8')
        if 'mCalls:' not in dump or 'mCallAudioManager:' not in dump:
            raise SmokeFailure('Unrecognized Android Telecom dump')
        return dump.split('mCalls:', 1)[1].split('mCallAudioManager:', 1)[0]

    number = '6505550107'  # Fictional number injected into the emulator modem.
    if 'Call id=' in current('before'):
        raise SmokeFailure('Expected the fresh phone AVD to start with no calls')
    try:
        phone.adb('emu', 'gsm', 'call', number)
        wait_for('simulated incoming call', 18, lambda: 'state=RINGING' in current('ringing'))
        phone.adb('shell', 'input', 'keyevent', 'KEYCODE_CALL')
        wait_for('simulated answered call', 18, lambda: 'state=ACTIVE' in current('answered'))
    finally:
        phone.adb('emu', 'gsm', 'cancel', number)
    wait_for('idle Android Telecom', 18, lambda: 'Call id=' not in current('ended'))
    print('PASS simulated Android call rang, was answered, and returned to idle', flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sdk_home = os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT')
    parser.add_argument('--sdk', type=Path, default=sdk_home, required=not sdk_home,
                        help='Android SDK root, defaults to ANDROID_HOME or ANDROID_SDK_ROOT')
    parser.add_argument('--avdmanager', type=Path, help='override the SDK avdmanager executable')
    parser.add_argument('--phone-apk', type=Path, default=ROOT / '.gradle-build/phone-app/outputs/apk/production/debug/phone-app-production-debug.apk')
    parser.add_argument('--glasses-apk', type=Path, default=ROOT / '.gradle-build/glasses-app/outputs/apk/debug/glasses-app-debug.apk')
    parser.add_argument('--console-port', type=int, default=5574,
                        help='starting emulator console port for four consecutive localhost ports')
    scratch = Path(os.environ.get('STORAGE_SCRATCH_DIR', ROOT / 'work'))
    parser.add_argument('--work-dir', type=Path, default=scratch / 'virtual-pair')
    args = parser.parse_args()
    if platform.system() != 'Darwin' or platform.machine() != 'arm64':
        parser.error('The current smoke test is validated on Apple Silicon macOS')
    if args.console_port % 2 or not 5554 <= args.console_port <= 5580:
        parser.error('--console-port must be even and between 5554 and 5580')

    sdk = args.sdk.resolve()
    adb, emulator = sdk / 'platform-tools/adb', sdk / 'emulator/emulator'
    tools = sdk / 'cmdline-tools/latest'
    avdmanager = args.avdmanager or tools / 'bin/avdmanager'
    requirements = (adb, emulator, avdmanager, sdk / Path(*IMAGE.split(';')) / 'system.img',
                    args.phone_apk, args.glasses_apk)
    missing = [str(path) for path in requirements if not path.is_file()]
    if missing:
        parser.error('Missing required files. See docs/testing-strategy.md:\n' + '\n'.join(missing))

    work = args.work_dir.resolve()
    work.mkdir(parents=True, exist_ok=True)
    logs = Path(tempfile.mkdtemp(prefix='run-', dir=work))
    print(f'Local logs: {logs}', flush=True)
    run_id = logs.name.removeprefix('run-')
    phone = VirtualDevice(adb, 'phone', args.console_port, f'GlassBridge_{run_id}_phone')
    glasses = VirtualDevice(adb, 'glasses', args.console_port + 2, f'GlassBridge_{run_id}_glasses')
    try:
        require_console_ports(args.console_port)
        with tempfile.TemporaryDirectory(prefix='avd-', dir=work) as temporary:
            avd_home = Path(temporary)
            env = dict(os.environ, ANDROID_HOME=str(sdk), ANDROID_SDK_ROOT=str(sdk),
                       ANDROID_AVD_HOME=temporary, ANDROID_TMP=temporary)
            env['AVDMANAGER_OPTS'] = f'"-Dcom.android.sdkmanager.toolsdir={tools}"'
            for device in (phone, glasses):
                device.create(avdmanager.resolve(), avd_home, env)
            try:
                for device in (phone, glasses):
                    device.start(emulator, env, logs)
                for device in (phone, glasses):
                    device.wait_for_boot()
                print('PASS both disposable Android 14 devices booted', flush=True)
                phone.adb('install', '-g', str(args.phone_apk.resolve()))
                glasses.adb('install', '-g', str(args.glasses_apk.resolve()))
                pair_devices(phone, glasses, logs)
                print('PASS Android Settings bonded the virtual pair', flush=True)
                test_transport(phone, glasses, logs)
                test_call(phone, logs)
            finally:
                try:
                    phone.close()
                finally:
                    glasses.close()
    except (SmokeFailure, OSError, subprocess.TimeoutExpired, ET.ParseError) as error:
        print(f'FAIL {error}', file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
