#!/usr/bin/env python3
"""Check the test bridge is absent in production and present in scenario APKs."""
import argparse
from pathlib import Path
import zipfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--expect', choices=('production', 'scenario'), default='production')
parser.add_argument('apk', type=Path)
args = parser.parse_args()
markers = (
    'DeviceTestBridgeService',
    'ScenarioWire',
    'FlowScenarioInstrumentation',
    'com.kailor.rokidgemini.phone.permission.SCENARIO_TEST',
)
found = set()
with zipfile.ZipFile(args.apk) as archive:
    for name in archive.namelist():
        if name == 'AndroidManifest.xml' or (name.startswith('classes') and name.endswith('.dex')):
            data = archive.read(name)
            for marker in markers:
                if marker.encode() in data or marker.encode('utf-16le') in data:
                    found.add(marker)
if args.expect == 'production' and found:
    raise SystemExit('Production APK contains test-only code/permission: ' + ', '.join(sorted(found)))
if args.expect == 'scenario':
    required = set(markers) - {'FlowScenarioInstrumentation'}
    if not required.issubset(found):
        raise SystemExit('Scenario target APK is missing: ' + ', '.join(sorted(required - found)))
print(f'{args.expect.capitalize()} APK test-boundary check passed: {args.apk.name}')
