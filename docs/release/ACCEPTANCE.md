# Phase 7 Acceptance — NeuroAgent v1

Legend: **PASS** / **PENDING** / **BLOCKED**.

## Release integrity

| # | Criterion | Result | Evidence |
|---|-----------|--------|----------|
| A1 | Release APK is signed | PASS | `apksigner` — `Verifies`, exit 0 |
| A2 | Signed with the registered key | PASS | cert `7e69417b…b67b9f6` = keystore |
| A3 | `versionCode` > previous | PASS | `2 > 1` |
| A4 | `applicationId` unchanged | PASS | `com.neuroagent` |
| A5 | Rebuildable from source | PASS | `assembleRelease` from clean clone + `keystore.properties` |
| [service] | Builds unsigned without secrets | PASS | `hasReleaseSigning` false → `signingConfig` null |

## Functionality

| # | Criterion | Result | Evidence |
|---|-----------|--------|----------|
| B1 | Termux workflow panel present | PASS | `TermuxPushScreen`, «Пульт» tab |
| B2 | `RUN_COMMAND` permission declared | PASS | aapt `uses-permission: com.termux.permission.RUN_COMMAND` |
| B3 | six-step workflow wired | PASS | install, tunnel, agent start, live log, manual actions, stop |
| B4 | push-screen script under CI | PASS | `bash -n termux/push-screen.sh` in `dimonich.yml` |
| B5 | runtime Termux path exercised on device | BLOCKED | no device attached |

## Process

| # | Criterion | Result | Evidence |
|---|-----------|--------|----------|
| C1 | Phase 0 audit documented | PASS | `docs/requirements/*`, `docs/legal/*` |
| C2 | Requirements traceable | PASS | `REQUIREMENT_MATRIX.md` |
| C3 | Signing runbook + backup steps | PENDING | backup physically performed: no |
| C4 | Distribution + commercial notes | PASS | `DISTRIBUTION.md`, `COMMERCIAL_READINESS.md` |
| C5 | Device update test | BLOCKED | `adb devices` empty (2026-12-07) |
| C6 | CI covers the new code | PASS | `push-screen.sh` added to bash -n gate |

## Open items carried forward

- OneBox — `blocked — no upstream` (no occurrence in tree).
- Device update test (C5) — hardware required.
- Key backup (C3) — physical media required.
- Third-party license re-audit before sale.