# Commercial Readiness — NeuroAgent v1

Scope note: the code is GPL-3.0-only. GPLv3 permits commercial distribution *and*
sale; what it forbids is shipping a modified binary without source and without
the same freedoms downstream. That constrains the business model, not the right to
sell.

## What is ready

| Area | State |
|------|-------|
| Signed, rebuildable release | yes — Stage A/C evidence in `WORKPLAN.md` |
| Update compatibility | yes — same `applicationId` + cert, `versionCode` monotonic |
| CI without secrets (F-Droid) | yes — `reproducible.yml` builds unsigned |
| License inventory | `docs/legal/LICENSE_INVENTORY.md` (third-party re-audit pending) |
| Key custody | runbook defined; physical backups **pending** |

## Blockers before sale

1. **Key backup not yet physically performed** — run `SIGNING_RUNBOOK.md` steps 1–4.
2. **Third-party license audit** — confirm licenses of `third_party/` and the
   Gradle dependency tree.
3. **OneBox** — still `blocked — no upstream`; not part of a saleable feature set.
4. **Device update test** — blocked on hardware; see `UPDATE_PATH.md`.

## GPLv3 obligations for a paid distribution

- Ship (or offer in writing) the complete corresponding source for the exact
  binary, including the build scripts that produce it.
- Preserve copyright notices; do not add restrictions on redistribution.
- If combined with proprietary modules, they must be separable; do not link them
  into the GPL binary in a way that makes the combination non-free.
- Anti-tivoisation: a distributed device may not lock out modified versions.

## Commercial variants that stay compliant

- Paid support, hosted cluster services, managed deployment.
- Separate proprietary tools that talk to NeuroAgent over a network boundary
  (not linked into the GPL binary).
- Dual-licensing is only possible with the consent of every copyright holder.