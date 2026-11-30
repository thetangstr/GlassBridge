#!/usr/bin/env python3
"""Align, sign, and verify a matched production APK pair. Does not build or publish."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]


def run(*args):
    result = subprocess.run([str(arg) for arg in args], capture_output=True, text=True)
    if result.returncode:
        raise RuntimeError(f'{Path(str(args[0])).name} failed:\n{result.stderr.strip()}')
    return result.stdout


def required_file(name):
    value = os.environ.get(name)
    if not value:
        raise ValueError(f'Set {name} to an absolute path outside source control.')
    path = Path(value)
    if not path.is_absolute() or not path.is_file():
        raise ValueError(f'{name} must identify an existing absolute file path.')
    return path


def password_file(name, fallback=None):
    path = required_file(name) if os.environ.get(name) or fallback is None else fallback
    if not path.stat().st_size:
        raise ValueError(f'{name} must not be empty.')
    if os.name == 'posix' and path.stat().st_mode & 0o077:
        raise ValueError(f'{name} must have owner-only permissions (chmod 600).')
    return path


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--phone', type=Path, default=ROOT / '.gradle-build/phone-app/outputs/apk/production/release/phone-app-production-release-unsigned.apk')
    parser.add_argument('--glasses', type=Path, default=ROOT / '.gradle-build/glasses-app/outputs/apk/release/glasses-app-release-unsigned.apk')
    parser.add_argument('--output', type=Path, help='New output directory; defaults to dist/release/VERSION')
    args = parser.parse_args()
    version = (ROOT / 'VERSION').read_text().strip()
    if not re.fullmatch(r'\d+\.\d+\.\d+(?:\.\d+)?(?:-[A-Za-z0-9.-]+)?', version):
        raise ValueError('VERSION must be a numeric release version, optionally with a prerelease suffix.')
    output = args.output or ROOT / 'dist/release' / version
    if output.exists():
        raise ValueError('Output already exists; choose a new directory or review the previous artifacts.')
    sdk = os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT')
    build_tools = os.environ.get('GLASSBRIDGE_BUILD_TOOLS')
    if not build_tools and not sdk:
        raise ValueError('Set ANDROID_HOME or GLASSBRIDGE_BUILD_TOOLS.')
    tools = Path(build_tools) if build_tools else Path(sdk) / 'build-tools/34.0.0'
    for name in ('aapt2', 'zipalign', 'apksigner'):
        if not (tools / name).is_file():
            raise ValueError(f'Missing SDK tool: {name}')
    keystore = required_file('GLASSBRIDGE_KEYSTORE')
    store_pass = password_file('GLASSBRIDGE_STORE_PASS_FILE')
    key_pass = password_file('GLASSBRIDGE_KEY_PASS_FILE', store_pass)
    alias = os.environ.get('GLASSBRIDGE_KEY_ALIAS')
    if not alias:
        raise ValueError('Set GLASSBRIDGE_KEY_ALIAS.')
    pairs = [('phone', args.phone, 'com.kailor.rokidgemini.phone'),
             ('glasses', args.glasses, 'com.kailor.rokidgemini.glasses')]
    codes = []
    # Validate both inputs before creating signed artifacts.
    for label, source, package in pairs:
        if not source.is_file():
            raise ValueError(f'Missing {label} unsigned APK; build production releases first.')
        run('python3', ROOT / 'scripts/check_release_boundary.py', source)
        badging = run(tools / 'aapt2', 'dump', 'badging', source)
        match = re.search(r"package: name='([^']+)' versionCode='([^']+)' versionName='([^']+)'", badging)
        if not match or match[1] != package or match[3] != version:
            raise ValueError(f'{label} APK package/version does not match VERSION.')
        codes.append(match[2])
        manifest = run(tools / 'aapt2', 'dump', 'xmltree', source, '--file', 'AndroidManifest.xml')
        for attribute in ('debuggable', 'testOnly'):
            for line in manifest.splitlines():
                if f'android:{attribute}(' in line and not re.search(r'=(?:false|\(type 0x12\)0x0)\s*$', line):
                    raise ValueError(f'{label} APK has {attribute} enabled or unrecognized encoding.')
    if codes[0] != codes[1] or not codes[0].isdigit() or int(codes[0]) <= 0:
        raise ValueError('Production APK version codes must be positive and match.')
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='.glassbridge-release-', dir=output.parent) as temp:
        temp = Path(temp)
        fingerprints = []
        info = [f'GlassBridge {version}', f'Android versionCode: {codes[0]}']
        commit = subprocess.run(['git', 'rev-parse', 'HEAD'], cwd=ROOT, capture_output=True, text=True)
        info.append('Source commit: ' + (commit.stdout.strip() if commit.returncode == 0 else 'uncommitted'))
        for label, source, _ in pairs:
            aligned = temp / f'{label}-aligned.apk'
            target = temp / f'GlassBridge-{version}-{label}.apk'
            run(tools / 'zipalign', '-f', '4', source, aligned)
            sign_args = [tools / 'apksigner', 'sign', '--ks', keystore,
                         '--ks-key-alias', alias, '--ks-pass', f'file:{store_pass}']
            # apksigner consumes successive lines when both options share a file.
            # Omit key-pass for a shared file so it first tries the store password.
            if not key_pass.samefile(store_pass):
                sign_args.extend(['--key-pass', f'file:{key_pass}'])
            run(*sign_args, '--out', target, aligned)
            run(tools / 'zipalign', '-c', '4', target)
            certificates = run(tools / 'apksigner', 'verify', '--verbose', '--print-certs', target)
            sha = re.findall(r'^Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]+)$', certificates, re.M)
            if len(sha) != 1:
                raise ValueError(f'{label} APK must have exactly one verified signer.')
            fingerprints.append(sha[0].lower())
            info.append(f'Unsigned {label} SHA-256: {digest(source)}')
            aligned.unlink()
            # v4 sidecars are not needed for ordinary APK installation.
            sidecar = Path(str(target) + '.idsig')
            if sidecar.exists(): sidecar.unlink()
        if fingerprints[0] != fingerprints[1]:
            raise ValueError('Phone and glasses signing certificates differ.')
        (temp / 'SIGNING_CERTIFICATES.txt').write_text(
            f'GlassBridge {version}\nPhone and glasses signer certificate SHA-256: {fingerprints[0]}\n')
        (temp / 'BUILD_INFO.txt').write_text('\n'.join(info) + '\n')
        files = sorted(temp.iterdir())
        (temp / 'SHA256SUMS').write_text(''.join(f'{digest(path)}  {path.name}\n' for path in files))
        temp.rename(output)
    print(f'Verified signed production APK pair: {output}')
    print('Review SHA256SUMS, signing certificate, source commit, and device evidence before publishing.')


if __name__ == '__main__':
    try:
        main()
    except (ValueError, RuntimeError, OSError) as error:
        raise SystemExit(str(error))
