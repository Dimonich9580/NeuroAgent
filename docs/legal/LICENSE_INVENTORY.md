# License Inventory — NeuroAgent v1

## Repository license

- **GPL-3.0-only**. `LICENSE` contains the GNU General Public License, Version 3,
  29 June 2007. `README.md` states: «Лицензия: **GPL-3.0-only**».
- Source headers carry the GPLv3-or-later notice; the project license is
  `GPL-3.0-only` per the README.

## Upstream provenance

- Upstream: `github.com/Dimonich9580/NeuroAgent`
- Baseline revision: `4300076` (origin/main)
- Legacy rename point: `kai9000 → dimonich` (`a23b7fb`)

## Artifacts

| Artifact | Path | License / status |
|----------|------|------------------|
| Release APK (signed) | `app/build/outputs/apk/release/app-release.apk` | GPL-3.0-only |
| Keystore | `C:\NA\neuroagent-local.jks` | private, never committed |
| Signing material | `keystore.properties` | gitignored |

## Third-party components

| Component | Path | License (recorded from upstream metadata, not re-audited) |
|-----------|------|-----------------------------------------------------------|
| llama.cpp | `third_party/llama.cpp` | MIT |
| AndroidX / Compose / Kotlin | Gradle dependencies | Apache-2.0 / respective OSS licenses |
| OkHttp | Gradle dependency | Apache-2.0 |

Follow-up: re-audit `third_party/` and Gradle dependency licenses before the
Stage G release documentation set is signed off.