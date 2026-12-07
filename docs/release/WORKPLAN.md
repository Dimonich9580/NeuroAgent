# NeuroAgent v1 — Release Workplan

Status: active
Baseline commit: `4300076` (origin/main, `Dimonich9580/NeuroAgent`)
License: GPL-3.0-only

## 1. Objective

Ship NeuroAgent v1 as a signed, TZ-compliant release that is rebuildable from the
repository: same `applicationId`, same signing certificate, `versionCode` strictly
greater than the previously distributed build.

## 2. Locked decisions

| # | Decision | Value |
|---|----------|-------|
| 1 | Reference UI base | Termux terminal workflow (`termux/install.sh` → `termux/tunnel.sh` → `Dimonich.termux_entry` via tmux). Kivy `apk/main.py` is a packaged variant, not the baseline. |
| 2 | Termux integration | `RUN_COMMAND` intent (`com.termux.permission.RUN_COMMAND`, `allow-external-apps=true`). `TerminalScreen.kt` remains the manual fallback. No Chaquopy. |
| 3 | OneBox | `blocked — no upstream`. No occurrence in the tree; kept in TZ scope until upstream source exists. |
| 4 | Signing and distribution | Release signed from gitignored `keystore.properties` or `NEUROAGENT_KEYSTORE_*` env vars; missing secrets degrade to an unsigned APK for F-Droid. Update path keeps `applicationId`, certificate and `versionCode` monotonicity. |

## 3. Stages

### Stage A — Release baseline (this commit)
- `app/build.gradle.kts`: `signingConfigs.release` from `keystore.properties` / env; `versionCode = 2`, `versionName = "0.1.1"`.
- `.gitignore`: `keystore.properties`, `*.jks`, `*.keystore` (already present).
- Local `keystore.properties` (never committed).
- `assembleRelease`, then `apksigner verify --print-certs` vs `keytool -list` → record MATCH.

### Stage B — Phase 0 audit
- `docs/requirements/REQUIREMENT_MATRIX.md`
- `docs/legal/LICENSE_INVENTORY.md`
- `docs/requirements/reference/*` (reference states, screen inventory)

### Stage C — Kai9000 / Termux shell port
- Push-screen workflow: install → tunnel → agent start → live log → manual actions → stop.

### Stage D — Device update test
- Install previous signed build, then upgrade with the new one; verify signature lineage and data retention.

### Stage E — CI
- Reproducible build job; unsigned fallback must pass without secrets.

### Stage F — Key backup and dependency hygiene
- Keystore backups, Python version pins, alpha dependency decision.

### Stage G — Release documentation
- `docs/release/{SIGNING_RUNBOOK,UPDATE_PATH,DISTRIBUTION,COMMERCIAL_READINESS}.md`

### Stage H — Phase 7 acceptance
- Acceptance checklist against the approved plan.

## 4. Acceptance criteria

- Release APK rebuildable from a clean clone + `keystore.properties`.
- `apksigner verify` passes; certificate SHA-256 equals the registered fingerprint.
- `versionCode` 2 > 1; `applicationId` unchanged.
- CI builds unsigned when no key is present.

## 5. Stage A evidence

Build: `gradlew :app:assembleRelease` → `BUILD SUCCESSFUL in 7m 52s`.

| Item | Value |
|------|-------|
| APK | `app/build/outputs/apk/release/app-release.apk` |
| Size | 13 626 542 B |
| SHA-256 | `ba7c632da129c64bd17ad4aa06b50bbb2bcb2870d4f20ddc24989bd6e1bc7c2b` |
| package | `com.neuroagent`, `versionCode='2'`, `versionName='0.1.1'` |
| minSdk / targetSdk | 26 / 35 |
| native-code | `arm64-v8a`, `x86_64` |
| apksigner | `Verifies`; v2 scheme `true` (v1 not required at minSdk 26) |
| Signer cert SHA-256 | `7e69417b4c12ab6e63ad49bd24221878acf8b656e62626a7087a0a267b67b9f6` |
| Keystore cert SHA-256 | `7E:69:41:7B:4C:12:AB:6E:63:AD:49:BD:24:22:18:78:AC:F8:B6:56:E6:26:26:A7:08:7A:0A:26:7B:67:B9:F6` |

Result: **MATCH** — signer certificate equals keystore `neuroagent` certificate and the
previously registered fingerprint `7e69417b…b67b9f6`.

## 6. Stage C evidence

Termux push panel + RUN_COMMAND bridge.

| Item | Value |
|------|-------|
| New sources | `app/src/main/java/com/neuroagent/termux/TermuxBridge.kt`, `app/src/main/java/com/neuroagent/ui/TermuxPushScreen.kt`, `termux/push-screen.sh` |
| Manifest | `com.termux.permission.RUN_COMMAND` + `<queries><package com.termux/></queries>` |
| Navigation | new `push` tab ("Пульт") between Терминал and Настройки |
| Build | `BUILD SUCCESSFUL in 10m 7s` |
| APK size | 13 626 620 B |
| APK SHA-256 | `0ef356a9474fb7c8b5a046f1d5d260090b1997effa8244c706c62f86a6365408` |
| apksigner | `Verifies`; signer cert `7e69417b…b67b9f6` (MATCH) |
| aapt | `uses-permission: name='com.termux.permission.RUN_COMMAND'` present |

