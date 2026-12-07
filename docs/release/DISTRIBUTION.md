# Distribution — NeuroAgent v1

## Channels

| Channel | Who signs | Path |
|---------|-----------|------|
| Direct / sideload | project keystore (`neuroagent`) | `gradlew :app:assembleRelease` with `keystore.properties` or `NEUROAGENT_KEYSTORE_*` |
| F-Droid | F-Droid's own key | build with **no** secrets; the release variant degrades to unsigned |
| Internal testers | project keystore | same as direct |

F-Droid rebuilds from source with its own signature. That is why the missing-key
fallback must keep building — it is the upstream path, not an accident.

## What ships

- `app/build/outputs/apk/release/app-release.apk` — signed, `versionCode` 2,
  `versionName` 0.1.1.
- Source at the tagged commit; GPL-3.0-only (`LICENSE`).

## Pre-release gate

1. `apksigner verify` passes; cert `7e69417b…b67b9f6`.
2. `versionCode` strictly greater than the last published build.
3. CI green: `reproducible.yml` (two unsigned builds, identical hashes),
   `dimonich.yml` (python, bash -n incl. `termux/push-screen.sh`, docker, kind).
4. `docs/release/SIGNING_RUNBOOK.md` backup steps completed and restore-tested.
5. `docs/legal/LICENSE_INVENTORY.md` third-party audit closed.

## Store metadata

- `applicationId`: `com.neuroagent`
- min `SDK` 26, target `SDK` 35
- ABIs: `arm64-v8a`, `x86_64`
- Permissions of note: `com.termux.permission.RUN_COMMAND`, Shizuku API, INTERNET,
  ACCESSIBILITY (opt-in service)

## Signing-key continuity

One keystore for the life of `com.neuroagent`. A distribution that changes the
certificate cannot update an installed build — it is a new app, not an upgrade.