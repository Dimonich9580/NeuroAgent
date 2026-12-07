# Requirement Matrix — Phase 0 audit

Status legend: **DONE** / **PENDING** / **BLOCKED**.

| ID | Requirement | Status | Evidence |
|----|-------------|--------|----------|
| R-SIGN-01 | Release APK is signed with `neuroagent-local.jks` (alias `neuroagent`) | DONE | `apksigner verify` — `Verifies`, v2 `true` |
| R-CERT-01 | Signer certificate equals the registered keystore certificate | DONE | `7e69417b…b67b9f6` (APK) = `7E:69:41:7B…B9:F6` (keystore) |
| R-VER-01 | `versionCode` strictly greater than previous build | DONE | `2 > 1` (aapt: `versionCode='2'`) |
| R-NAME-01 | `versionName` reflects the release | DONE | `0.1.1` |
| R-APPID-01 | `applicationId` unchanged for update compatibility | DONE | `com.neuroagent` |
| R-ABI-01 | Native ABIs preserved | DONE | `arm64-v8a`, `x86_64` |
| R-REPROD-01 | No VCS metadata in the APK | DONE | `vcsInfo.include = false` |
| R-CI-01 | Build succeeds without signing secrets (unsigned fallback) | DONE | `hasReleaseSigning` false → `signingConfig` resolves `null`; `reproducible.yml` builds unsigned twice |
| R-FDROID-01 | F-Droid can build without a private key | DONE | same fallback as R-CI-01 |
| R-SECRET-01 | Signing material never committed | DONE | `keystore.properties`, `*.jks`, `*.keystore` in `.gitignore`; `check-ignore` = true |
| R-TERMUX-01 | Termux workflow port (install → tunnel → agent start → live log → manual actions → stop) | DONE | `TermuxPushScreen` + `termux/push-screen.sh`; runtime check in Stage D |
| R-RUNCMD-01 | `RUN_COMMAND` intent integration (`com.termux.permission.RUN_COMMAND`, `allow-external-apps=true`) | DONE | `TermuxBridge`, manifest permission + `<queries>`, aapt confirms permission |
| R-ONBOX-01 | OneBox upstream source | BLOCKED | `blocked — no upstream`: 0 occurrences in tree |
| R-UPD-01 | Device update test: previous signed build → new signed build | BLOCKED | no device attached; procedure frozen in `UPDATE_PATH.md` |
| R-KEYBACKUP-01 | Keystore backup and restore procedure | PENDING | runbook in `SIGNING_RUNBOOK.md`; physical backup not yet performed |
| R-DOC-01 | Release documentation set | DONE | `docs/release/{WORKPLAN,SIGNING_RUNBOOK,UPDATE_PATH,DISTRIBUTION,COMMERCIAL_READINESS,ACCEPTANCE}.md` |
| R-ACCEPT-01 | Phase 7 acceptance checklist | DONE | `docs/release/ACCEPTANCE.md` |