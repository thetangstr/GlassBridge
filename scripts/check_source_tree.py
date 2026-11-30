#!/usr/bin/env python3
"""Review prospective Git contents for accidental local/private build artifacts."""
from pathlib import Path
import hashlib
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
files = subprocess.run(
    ['git', 'ls-files', '--cached', '--others', '--exclude-standard', '-z'],
    cwd=ROOT, capture_output=True, check=True,
).stdout.decode().split('\0')
errors = []
for name in filter(None, files):
    path = ROOT / name
    if not path.is_file():
        continue
    if path.suffix.lower() in {'.keystore', '.jks', '.apk', '.aab', '.pcm', '.wav', '.aiff', '.mp4'}:
        errors.append(f'{name}: local signing/build/audio artifact must not be published')
        continue
    if name == 'HANDOFF_MEMO.md' or name.startswith(('work/', 'dist/', 'outputs/', '.release-signing/')):
        errors.append(f'{name}: private/local-only path')
        continue
    if path.suffix.lower() == '.jar':
        if name != 'gradle/wrapper/gradle-wrapper.jar':
            errors.append(f'{name}: unreviewed binary JAR')
        continue
    try:
        text = path.read_text(encoding='utf-8')
    except UnicodeDecodeError:
        errors.append(f'{name}: unreviewed non-text asset')
        continue
    # Split literal patterns so this check does not match its own implementation.
    patterns = {
        'absolute personal home path': '/' + 'Users/' + r'[^\s/]+/',
        'private development IPv4 address': r'192' + r'\.168\.\d{1,3}\.\d{1,3}',
        'literal MAC address': r'\b(?:[0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}\b',
        'private-key block': '-----BEGIN ' + r'(?:RSA |EC |OPENSSH )?PRIVATE KEY-----',
    }
    for reason, pattern in patterns.items():
        if re.search(pattern, text):
            errors.append(f'{name}: {reason}; redact or explicitly review before publishing')
wrapper = ROOT / 'gradle/wrapper/gradle-wrapper.jar'
expected = '498495120a03b9a6ab5d155f5de3c8f0d986a449153702fb80fc80e134484f17'
if not wrapper.exists() or hashlib.sha256(wrapper.read_bytes()).hexdigest() != expected:
    errors.append('Gradle wrapper JAR does not match the pinned official checksum')
if errors:
    print('\n'.join(errors), file=sys.stderr)
    sys.exit(1)
print(f'Source-tree guard passed ({len(list(filter(None, files)))} prospective files; wrapper checksum verified)')
