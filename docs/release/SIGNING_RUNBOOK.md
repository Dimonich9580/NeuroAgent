# Signing Runbook — NeuroAgent v1

## Material

| Item | Value |
|------|-------|
| Keystore | `C:\NA\neuroagent-local.jks` (PKCS12) |
| Alias | `neuroagent` |
| Certificate | `CN=NeuroAgent Local, OU=Local, O=NeuroAgent, C=RU` |
| Cert SHA-256 | `7E:69:41:7B:4C:12:AB:6E:63:AD:49:BD:24:22:18:78:AC:F8:B6:56:E6:26:26:A7:08:7A:0A:26:7B:67:B9:F6` |
| Validity | 2026-12-05 → 2054-04-22 |
| Key algorithm | 2048-bit RSA, SHA256withRSA |

Passwords are never stored in the repository. They live in the gitignored
`keystore.properties` or in `NEUROAGENT_KEYSTORE_*` environment variables
(`NEUROAGENT_KEYSTORE_FILE`, `NEUROAGENT_KEYSTORE_PASSWORD`,
`NEUROAGENT_KEYSTORE_ALIAS`, `NEUROAGENT_KEY_PASSWORD`).

## Build a signed release

```powershell
$env:JAVA_HOME = 'C:\Users\Дмитрий\toolchains\jdk17\jdk-17.0.21+9'
$env:ANDROID_HOME = 'C:\NA\android-sdk'
cd C:\NA\neuroagent-build
.\gradlew.bat --no-daemon :app:assembleRelease
```

Without `keystore.properties` or the env vars the release variant builds
**unsigned** (`signingConfig` resolves `null`); this is the F-Droid path and must
keep working.

## Verify

```powershell
& 'C:\NA\android-sdk\build-tools\35.0.0\apksigner.bat' verify --print-certs `
  'app\build\outputs\apk\release\app-release.apk'
& 'C:\Users\Дмитрий\toolchains\jdk17\jdk-17.0.21+9\bin\keytool.exe' -list -v `
  -keystore 'C:\NA\neuroagent-local.jks'
```

The `apksigner` SHA-256 digest must equal the `keytool` SHA256 fingerprint.

## Key backup (required before the first public release)

1. Copy `neuroagent-local.jks` to **two** offline locations (separate physical
   media, not cloud sync).
2. Record the keystore SHA-256 (`Get-FileHash -Algorithm SHA256`) next to each
   copy so a corrupt backup is detectable.
3. Store the password in the organisation's secret manager, independent of the
   keystore copies.
4. **Restore test**: on a clean machine, point `keystore.properties` at the backup
   copy and run `:app:assembleRelease`; `apksigner` must show the same
   `7e69417b…b67b9f6` fingerprint.
5. Rotation is **not** an option for existing installs — a new certificate makes
   every update fail with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. This keystore is
   the only key that may sign future builds of this `applicationId`.

## Dependency decisions

- **AndroidX `security-crypto` stays at `1.1.0-alpha06`.** There is no stable
  `1.1.x`; the alternatives are the older, unmaintained `1.0.0` or pulling the API
  out of `EncryptedSharedPreferences`. Accepted risk, with a migration task when
  `1.1.0` goes stable.
- **Python pins stay ranged** in `requirements.txt` (`httpx<0.29`,
  `pydantic<3`, `pydantic-settings>=2.2,<3`, `redis<9`). `pydantic-settings` 2.x
  is mandatory — `DimonichConfig` fails on 1.x because of `SettingsConfigDict`.
  For byte-reproducible cluster images, generate `pip freeze` at image build time;
  the range file is the contract, not the lock.