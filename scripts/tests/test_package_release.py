"""Release packaging contract tests; no real signing keys or SDK invocations."""
import importlib.util
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch

SPEC = importlib.util.spec_from_file_location('package_release', Path(__file__).parents[1] / 'package-release.py')
PACKAGE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(PACKAGE)


class ReleasePackagingTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        (self.root / 'VERSION').write_text('1.0.0.0\n')
        self.tools = self.root / 'tools'
        self.tools.mkdir()
        for name in ['aapt2', 'zipalign', 'apksigner']:
            (self.tools / name).touch()
        self.phone = self.root / 'phone.apk'
        self.glasses = self.root / 'glasses.apk'
        self.phone.write_bytes(b'phone payload')
        self.glasses.write_bytes(b'glasses payload')
        self.key = self.root / 'local.jks'
        self.key.write_bytes(b'not a real key')
        self.password = self.root / 'password'
        self.password.write_text('PRIVATE_TEST_PASSWORD\n')
        self.password.chmod(0o600)
        self.output = self.root / 'result'
        self.env = dict(GLASSBRIDGE_KEYSTORE=str(self.key), GLASSBRIDGE_KEY_ALIAS='release',
                        GLASSBRIDGE_STORE_PASS_FILE=str(self.password), GLASSBRIDGE_BUILD_TOOLS=str(self.tools))
        self.calls = []
        self.debug = False
        self.version = '1.0.0.0'
        self.cert_mismatch = False

    def run_tool(self, *args):
        args = list(map(str, args))
        self.calls.append(args)
        if args[0].endswith('aapt2'):
            # Args contain absolute paths, so inspect their basenames.
            label = 'phone' if any(Path(arg).name == 'phone.apk' for arg in args) else 'glasses'
            if args[2] == 'badging':
                return f"package: name='com.kailor.rokidgemini.{label}' versionCode='10' versionName='{self.version}'"
            return 'A: http://schemas.android.com/apk/res/android:debuggable(0x0101000f)=' + ('true' if self.debug else 'false')
        if args[0].endswith('zipalign') and '-f' in args:
            shutil.copyfile(args[-2], args[-1])
        if args[0].endswith('apksigner') and args[1] == 'sign':
            # Model SDK PasswordRetriever: using one one-line file twice reaches EOF.
            if '--key-pass' in args:
                store = Path(args[args.index('--ks-pass') + 1].removeprefix('file:'))
                key = Path(args[args.index('--key-pass') + 1].removeprefix('file:'))
                if store.samefile(key) and len(store.read_text().splitlines()) < 2:
                    raise RuntimeError('SDK shared password stream reached EOF')
            shutil.copyfile(args[-1], args[args.index('--out') + 1])
        if args[0].endswith('apksigner') and args[1] == 'verify':
            cert = 'b' if self.cert_mismatch and 'glasses.apk' in args[-1] else 'a'
            return 'Signer #1 certificate SHA-256 digest: ' + cert * 64 + '\n'
        return ''

    def package(self):
        argv = ['package-release.py', '--phone', str(self.phone), '--glasses', str(self.glasses), '--output', str(self.output)]
        with patch.object(PACKAGE, 'ROOT', self.root), patch.object(PACKAGE, 'run', self.run_tool), \
             patch.dict(os.environ, self.env), patch('sys.argv', argv), \
             patch.object(PACKAGE.subprocess, 'run', return_value=subprocess.CompletedProcess([], 0, 'sourcecommit\n', '')):
            PACKAGE.main()

    def test_matched_pair_checksums_and_file_password_arguments(self):
        self.package()
        names = {path.name for path in self.output.iterdir()}
        self.assertEqual(names, {'GlassBridge-1.0.0.0-phone.apk', 'GlassBridge-1.0.0.0-glasses.apk',
                                 'SHA256SUMS', 'SIGNING_CERTIFICATES.txt', 'BUILD_INFO.txt'})
        for line in (self.output / 'SHA256SUMS').read_text().splitlines():
            checksum, name = line.split('  ')
            self.assertEqual(checksum, PACKAGE.digest(self.output / name))
        signs = [call for call in self.calls if len(call) > 1 and call[1] == 'sign']
        self.assertEqual(len(signs), 2)
        self.assertTrue(all('file:' + str(self.password) in call for call in signs))
        self.assertTrue(all('--key-pass' not in call for call in signs))
        self.assertNotIn('PRIVATE_TEST_PASSWORD', repr(self.calls))
        self.assertEqual(sum('check_release_boundary.py' in ' '.join(call) for call in self.calls), 2)

    def test_explicit_same_file_uses_store_password_fallback(self):
        alias = self.root / 'same-password-link'
        alias.symlink_to(self.password)
        self.env['GLASSBRIDGE_KEY_PASS_FILE'] = str(alias)
        self.package()
        signs = [call for call in self.calls if len(call) > 1 and call[1] == 'sign']
        self.assertEqual(len(signs), 2)
        self.assertTrue(all('--key-pass' not in call for call in signs))

    def test_distinct_key_password_file_is_explicit(self):
        key_password = self.root / 'distinct-key-password'
        key_password.write_text('PRIVATE_KEY_PASSWORD\n')
        key_password.chmod(0o600)
        self.env['GLASSBRIDGE_KEY_PASS_FILE'] = str(key_password)
        self.package()
        signs = [call for call in self.calls if len(call) > 1 and call[1] == 'sign']
        self.assertEqual(len(signs), 2)
        for call in signs:
            self.assertEqual(call[call.index('--key-pass') + 1], 'file:' + str(key_password))
        self.assertNotIn('PRIVATE_KEY_PASSWORD', repr(self.calls))

    def test_debuggable_rejected_before_signing(self):
        self.debug = True
        with self.assertRaisesRegex(ValueError, 'debuggable'):
            self.package()
        self.assertFalse(self.output.exists())

    def test_version_mismatch_rejected(self):
        self.version = '0.9.0'
        with self.assertRaisesRegex(ValueError, 'package/version'):
            self.package()
        self.assertFalse(self.output.exists())

    def test_different_certificates_not_promoted(self):
        self.cert_mismatch = True
        with self.assertRaisesRegex(ValueError, 'certificates differ'):
            self.package()
        self.assertFalse(self.output.exists())

    def test_output_not_overwritten(self):
        self.output.mkdir()
        with self.assertRaisesRegex(ValueError, 'already exists'):
            self.package()
        self.assertEqual(self.calls, [])

    @unittest.skipUnless(os.name == 'posix', 'POSIX permission policy')
    def test_password_file_requires_private_permissions(self):
        self.password.chmod(0o644)
        with self.assertRaisesRegex(ValueError, 'owner-only'):
            self.package()


if __name__ == '__main__':
    unittest.main()
