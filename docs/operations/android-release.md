# Android release operations

Run `release doctor` from the repository root. Java and SDK are discovered from the environment and local.properties. Signing credentials default to Credentials/GoListGo/AndroidSigning beside the repository. Override with GOLISTGO_CREDENTIALS_DIR, GOLISTGO_SIGNING_DIR or --keys.

- `release apk`: build, align, sign and verify the production APK
- `release bundle`: build, sign and verify the upload AAB
- `release install`: build and verify APK, then adb install -r without uninstall or downgrade
- `release verify`: verify both artefacts; use --kind apk or --kind bundle to verify one

Outputs are in dist/android. Set GOLISTGO_BUNDLETOOL to a trusted Google bundletool all-in-one JAR or place it at tools/android/bundletool.jar.

Keep distinct RSA app-signing and upload keys in encrypted recovery backups. Signing passwords are read from the external AndroidSigning/passwords.json file (app-signing and upload keys). No interactive fallback is provided. Keep this file outside Git and include it in encrypted recovery backups. Never commit private keys. Enrol the developer-owned app-signing key in Google Play and verify both certificates before publication. Test Play-to-local and local-to-Play updates before relying on interoperability. Never install debug-signed builds over the official application. Preserve legacy signing credentials and local data until migration is resolved.

## Validation and CMD chaining

When chaining release commands in Windows CMD, use `call release apk && call release bundle && call release verify` to preserve conditional failure handling. Standalone release commands do not require `call`.

Run regression tests with `python -m unittest discover -s tools -p test_android_release.py`.

## Recovery and application identity

The official new application ID is `net.golistgo.app`. The legacy published application uses `au.com.jobsheet.jsimplelist`; local data does not transfer automatically. Routine development uses `release install`, not a separately installed debug app.

The shared development recovery utility is maintained in JobSheet at `tools/backup/create_recovery_vault.py`. It inventories the external credentials directory, excluding Vault itself, and reads the master password from `Vault/password.txt`. Keep that password independently recoverable and do not distribute it alongside encrypted archives. Signing passwords are included in the encrypted credential inventory. The 7-Zip process briefly receives the master password in its arguments; normal output must not disclose it. Verify recovery on a separate device and retain independent encrypted copies.
