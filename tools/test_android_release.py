import unittest
import subprocess
import sys
from android_release import java_property, single, match_signer, verify_apk_signers, run

class ReleaseTests(unittest.TestCase):
    def test_windows_sdk(self):
        self.assertEqual(java_property(r'sdk.dir=C\:\\Users\\Example\\AppData\\Local\\Android\\Sdk', 'sdk.dir'), r'C:\Users\Example\AppData\Local\Android\Sdk')
    def test_missing_property(self):
        self.assertIsNone(java_property('other=1', 'sdk.dir'))
    def test_single(self):
        self.assertEqual(single([1], 'artifact'), 1)
        for items in ([], [1,2]):
            with self.assertRaises(RuntimeError): single(items, 'artifact')
    def test_signers(self):
        match_signer(['abc'], 'abc')
        for actual in ([], ['bad'], ['abc','abc']):
            with self.assertRaises(RuntimeError): match_signer(actual, 'abc')

    def test_apk_report_formats(self):
        digest = 'a' * 64
        for prefix in ('Signer #1', 'V3.0 Signer:', 'V3.1 Signer:'):
            verify_apk_signers(f'Number of signers: 1\n{prefix} certificate SHA-256 digest: {digest}', digest)

    def test_apk_report_rejects_invalid(self):
        digest = 'a' * 64
        line = f'V3.0 Signer: certificate SHA-256 digest: {digest}'
        for report in ('Number of signers: 2\n' + line, line,
                       'Number of signers: 1\n',
                       'Number of signers: 1\n' + line.replace(digest, 'b' * 64),
                       'Number of signers: 1\n' + line + '\n' + line.replace(digest, 'b' * 64)):
            with self.assertRaises(RuntimeError):
                verify_apk_signers(report, digest)

    def test_subprocess_failure(self):
        with self.assertRaises(subprocess.CalledProcessError) as error:
            run([sys.executable, '-c', 'raise SystemExit(7)'])
        self.assertEqual(error.exception.returncode, 7)

    def test_subprocess_capture(self):
        self.assertEqual(run([sys.executable, '-c', 'print(123)'], capture=True).strip(), '123')

if __name__ == '__main__': unittest.main()
