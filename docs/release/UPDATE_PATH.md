# Update Path — NeuroAgent v1

An installed release is upgradable in place only when three things hold. Break any
one and Android refuses the install with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`.

## Invariants

| Invariant | Value | Checked |
|-----------|-------|---------|
| `applicationId` | `com.neuroagent` | aapt `package: name='com.neuroagent'` |
| Signing certificate SHA-256 | `7e69417b4c12ab6e63ad49bd24221878acf8b656e62626a7087a0a267b67b9f6` | `apksigner verify --print-certs` |
| `versionCode` monotonic | `1 → 2` | aapt `versionCode='2'` |

## Artifact registry

| Build | File | Size | Notes |
|-------|------|------|-------|
| vc1 | `NeuroAgent-release-signed.apk` | 13 626 444 B | previously distributed |
| vc2 (Stage A) | `NeuroAgent-0.1.1-vc2-signed.apk` | 13 685 081 B | previous R2 artifact |
| vc2 (Stage C) | `app/build/outputs/apk/release/app-release.apk` | 13 626 620 B | SHA-256 `0ef356a9…65408`, Termux push panel |

## Procedure (requires a connected device)

```powershell
$adb = 'C:\NA\android-sdk\platform-tools\adb.exe'
& $adb devices                      # must list exactly one device

# 1. baseline: install the previous signed build
& $adb install -r 'C:\NA\NeuroAgent-0.1.1-vc2-signed.apk'

# 2. upgrade in place with the new signed build (same cert, higher versionCode)
& $adb install -r 'C:\NA\neuroagent-build\app\build\outputs\apk\release\app-release.apk'

# 3. confirm the installed version
& $adb shell dumpsys package com.neuroagent | Select-String 'versionCode|versionName'

# 4. data retention: app data must survive the upgrade
& $adb shell run-as com.neuroagent ls -R files

# 5. negative control: a build signed with a different key must be rejected
#    (expect INSTALL_FAILED_UPDATE_INCOMPATIBLE)
& $adb install -r '<differently-signed>.apk'
```

## Status

**BLOCKED — no device.** `adb devices` returned an empty device list on
2026-12-07. The procedure above is frozen and ready to run the moment a device is
attached; no code change is needed to execute it.