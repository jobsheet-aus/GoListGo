"""Build and verify GoListGo Android releases without Gradle signing secrets."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import ssl
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]

ANDROID = ROOT
OUTPUT = ROOT / 'dist' / 'android'
APP_ID = 'net.golistgo.app'
KEYS = {'apk': ('app-signing', 'golistgo-app'), 'bundle': ('upload', 'golistgo-upload')}


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def fingerprint(pem):
    return hashlib.sha256(ssl.PEM_cert_to_DER_cert(Path(pem).read_text())).hexdigest()


def java_property(text, name):
    for line in text.splitlines():
        if line.startswith(name + '='):
            return re.sub(r'\\([\\: =])', r'\1', line.split('=', 1)[1])
    return None


def run(args, *, capture=False, cwd=None, env=None):
    args = [str(a) for a in args]
    # Windows batch tools require cmd; no user-supplied shell fragments or passwords.
    if os.name == 'nt' and Path(args[0]).suffix.lower() in ('.bat', '.cmd'):
        for arg in args:
            require(not any(c in arg for c in '%!&|<>^\r\n"'), 'Unsupported character in batch-tool argument')
        args = '"' + os.environ.get('COMSPEC', 'cmd.exe') + '" /d /v:off /s /c "' + ' '.join('"' + a + '"' for a in args) + '"'
    p = subprocess.run(args, cwd=cwd, env=env, check=True, text=True,
                       stdout=subprocess.PIPE if capture else None)
    return p.stdout if capture else None


def single(items, label):
    items = list(items)
    require(len(items) == 1, f'Expected one {label}; found {len(items)}: {items}')
    return items[0]


def match_signer(actual, expected):
    require(actual == [expected], 'Unexpected signing certificate or signer count')


def verify_apk_signers(output, expected):
    counts = re.findall(r'^Number of signers:\s*(\d+)\s*$', output, re.M)
    require(counts == ['1'], f'Expected one APK signer; reported counts: {counts}')
    lines = [line.strip() for line in output.splitlines()
             if 'certificate SHA-256 digest:' in line]
    require(lines, 'No APK signer certificate digest reported')
    actual = []
    for line in lines:
        match = re.fullmatch(r'(?:Signer #\d+|V\d+(?:\.\d+)* Signer(?: #\d+)?):? certificate SHA-256 digest: ([0-9a-fA-F]{64})', line)
        require(match, f'Unrecognised APK certificate report: {line}')
        actual.append(match.group(1).lower())
    require(set(actual) == {expected}, f'Unexpected APK certificate(s): {actual}; expected {expected}')


class Release:
    def __init__(self, args):
        self.args = args
        self.keys = Path(args.keys or os.environ.get('GOLISTGO_SIGNING_DIR', Path(os.environ.get('GOLISTGO_CREDENTIALS_DIR', ROOT.parent / 'Credentials' / 'GoListGo')) / 'AndroidSigning')).resolve()
        java_home = os.environ.get('JAVA_HOME')
        java = shutil.which('java')
        require(java_home or java, 'Set JAVA_HOME to a JDK')
        self.java = Path(java_home) / 'bin' if java_home else Path(java).parent
        for name in ('java', 'jarsigner', 'keytool'):
            require(self.jdk(name).is_file(), f'JDK tool missing: {name}')
        local = ANDROID / 'local.properties'
        sdk = java_property(local.read_text(), 'sdk.dir') if local.exists() else None
        sdk = sdk or os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT')
        require(sdk, 'Android SDK location not configured')
        self.sdk = Path(sdk)
        require(self.sdk.is_dir(), f'SDK missing: {self.sdk}')
        candidates = []
        for folder in (self.sdk / 'build-tools').glob('*'):
            if re.fullmatch(r'\d+(\.\d+)+', folder.name) and all((folder / x).is_file() for x in ('apksigner.bat', 'zipalign.exe', 'aapt2.exe')):
                candidates.append(folder)
        require(candidates, 'No complete stable Android build-tools installation')
        self.bt = max(candidates, key=lambda p: tuple(map(int, p.name.split('.'))))
        self.adb = self.sdk / 'platform-tools' / 'adb.exe'
        self.wrapper = ANDROID / 'gradlew.bat'
        require(self.wrapper.is_file(), 'Gradle wrapper missing')
        self.bundletool = Path(os.environ.get('GOLISTGO_BUNDLETOOL', ROOT / 'tools' / 'android' / 'bundletool.jar'))
        for kind in KEYS:
            store, cert, _ = self.credential(kind)
            require(store.is_file() and cert.is_file(), f'Missing signing files: {store}, {cert}')
        require(self.expected('apk') != self.expected('bundle'), 'App and upload keys must be distinct')

    def jdk(self, name):
        return self.java / (name + '.exe')

    def credential(self, kind):
        stem, alias = KEYS[kind]
        return self.keys / (stem + '.p12'), self.keys / (stem + '.pem'), alias

    def signing_environment(self, kind):
        path = self.keys / 'passwords.json'
        try:
            values = json.loads(path.read_text(encoding='utf-8-sig'))
            password = values[KEYS[kind][0]]
        except (OSError, ValueError, KeyError, TypeError):
            raise RuntimeError(f'Missing or invalid signing password configuration: {path}') from None
        require(isinstance(password, str) and bool(password.strip()) and '\x00' not in password,
                f'Empty or invalid signing password: {kind}')
        return dict(os.environ, ANDROID_RELEASE_PASSWORD=password)

    def expected(self, kind):
        return fingerprint(self.credential(kind)[1])

    def doctor(self):
        print(f'Java: {self.java}\nSDK: {self.sdk}\nBuild tools: {self.bt}\nGradle: {self.wrapper}\nADB: {self.adb} ({"present" if self.adb.is_file() else "missing"})\nSigning directory: {self.keys}')
        for kind in KEYS:
            print(f'{kind} certificate SHA256: {self.expected(kind)}')
        print(f'Bundletool: {self.bundletool} ({"present" if self.bundletool.is_file() else "missing; required for AAB identity verification"})')
        print('PASS: environment and public certificate inspection (private key access not tested).')

    def bundle_identity(self, path):
        require(self.bundletool.is_file(), 'Bundletool missing; configure GOLISTGO_BUNDLETOOL or place bundletool.jar in tools/android')
        result = run([self.jdk('java'), '-jar', self.bundletool, 'dump', 'manifest', '--bundle=' + str(path), '--xpath=/manifest/@package'], capture=True)
        require(result.strip() == APP_ID, f'Unexpected bundle application ID: {result.strip()}')

    def verify(self, kind, path):
        require(path.is_file(), f'Artifact missing: {path}')
        if kind == 'apk':
            result = run([self.bt / 'apksigner.bat', 'verify', '--verbose', '--print-certs', path], capture=True)
            verify_apk_signers(result, self.expected(kind))
            badging = run([self.bt / 'aapt2.exe', 'dump', 'badging', path], capture=True)
            require(re.search(r"^package: name='" + re.escape(APP_ID) + r"'", badging, re.M), 'Unexpected APK application ID')
            run([self.bt / 'zipalign.exe', '-c', '-P', '16', '4', path])
        else:
            # Java JarFile verifies each payload entry on read, including its signer.
            run([self.jdk('java'), ROOT / 'tools' / 'VerifyAndroidBundle.java', path, self.credential(kind)[1]])
            self.bundle_identity(path)
        print(f'PASS: {kind} identity and signature: {path}')

    def artifact(self, kind):
        return OUTPUT / ('golistgo-release.apk' if kind == 'apk' else 'golistgo-release.aab')

    def build(self, kind):
        if kind == 'bundle':
            require(self.bundletool.is_file(), 'Bundletool required before building an AAB')
        signing_env = self.signing_environment(kind)
        task = 'assembleRelease' if kind == 'apk' else 'bundleRelease'
        location = ANDROID / 'app' / 'build' / 'outputs' / ('apk' if kind == 'apk' else 'bundle') / 'release'
        target = self.artifact(kind)
        OUTPUT.mkdir(parents=True, exist_ok=True)
        # Remove only the named final output, so failure cannot masquerade as success.
        target.unlink(missing_ok=True)
        run([self.wrapper, ':app:' + task], cwd=ANDROID)
        source = single(location.glob('*.apk' if kind == 'apk' else '*.aab'), 'release artifact')
        store, _, alias = self.credential(kind)
        with tempfile.TemporaryDirectory(prefix='release-', dir=OUTPUT) as tmp:
            signed = Path(tmp) / target.name
            if kind == 'apk':
                aligned = Path(tmp) / 'aligned.apk'
                run([self.bt / 'zipalign.exe', '-P', '16', '-f', '4', source, aligned])
                # Password is supplied only through the child process environment.
                run([self.bt / 'apksigner.bat', 'sign', '--ks', store, '--ks-type', 'PKCS12', '--ks-key-alias', alias, '--ks-pass', 'env:ANDROID_RELEASE_PASSWORD', '--key-pass', 'env:ANDROID_RELEASE_PASSWORD', '--out', signed, aligned], env=signing_env)
            else:
                self.bundle_identity(source)
                # Password is supplied only through the child process environment.
                run([self.jdk('jarsigner'), '-keystore', store, '-storetype', 'PKCS12', '-storepass:env', 'ANDROID_RELEASE_PASSWORD', '-signedjar', signed, source, alias], env=signing_env)
            self.verify(kind, signed)
            signed.replace(target)
        return target

    def install(self):
        require(self.adb.is_file(), 'ADB missing')
        device_output = run([self.adb, 'devices'], capture=True)
        devices = [line.split()[0] for line in device_output.splitlines() if line.endswith('\tdevice')]
        serial = self.args.serial or single(devices, ' authorised ADB device')
        require(serial in devices, 'Selected device is not authorised and connected')
        path = self.build('apk')
        run([self.adb, '-s', serial, 'install', '-r', path])
        print('PASS: installed update; no uninstall or downgrade attempted.')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=['doctor', 'apk', 'bundle', 'install', 'verify'])
    parser.add_argument('--keys', help='External signing directory')
    parser.add_argument('--serial', help='ADB device serial')
    parser.add_argument('--kind', choices=KEYS, help='Verify only this artifact')
    args = parser.parse_args()
    try:
        release = Release(args)
        if args.command == 'doctor':
            release.doctor()
        elif args.command == 'install':
            release.install()
        elif args.command == 'verify':
            for kind in ([args.kind] if args.kind else KEYS):
                release.verify(kind, release.artifact(kind))
        else:
            print(f'Output: {release.build(args.command)}')
    except (RuntimeError, OSError, ValueError, subprocess.CalledProcessError) as exc:
        print(f'ERROR: {exc}', file=sys.stderr)
        return 1
    return 0


if __name__ == '__main__':
    sys.exit(main())
