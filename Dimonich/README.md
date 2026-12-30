# Dimonich — детерминированный MLOps-оркестратор

Источник истины: [`../Dimonich.md`](../Dimonich.md). Код в этом каталоге
вырезан из спеки скриптом `scripts/extract_dimonich_md.py` — правь спеку,
затем перезапускай экстрактор, а не наоборот.

## Архитектура

```
Termux/APK (пульт)                Redis Stream              Кластер (исполнитель)
DimonichAgent.run_cycle()  ──►  dimonich:actions  ──►  StreamActionQueue.worker()
  метрики → пороги → действие        │                    handler: retrain/rollback/
  (детерминированно, без LLM)        │                    arch_switch/scale_up
                                     └── consumer group, pending TTL, retries
```

Пульт **решает** и пишет. Кластер **исполняет**. LLM в контуре решений нет:
иначе canary-gate и rollback теряют воспроизводимость.

## Файлы

| Файл | Роль |
|---|---|
| `Dimonich/config.py` | `DimonichConfig` (pydantic-settings 2.x, префикс `DIMONICH_`) |
| `Dimonich/core.py` | `DimonichAgent`: метрики → `_decide` → `_execute` → очередь |
| `Dimonich/queue.py` | `StreamActionQueue`: XADD/XREADGROUP, pending TTL, retries |
| `Dimonich/termux_entry.py` | вход пульта: `FileMetricsSource`/`HttpMetricsSource`, алерты |
| `cluster/handler.py` | `make_handler`: KFP retrain, KServe rollback, K8s scale |
| `cluster/worker_entry.py` | вход исполнителя: очередь + handler + graceful stop |
| `smoke.py` | смоук-прогон без Redis и кластера (фейки) |
| `apk/` | Kivy-пульт, `buildozer.spec`, foreground-сервис |
| `termux/` | `install.sh`, `tunnel.sh`, `mcp-server.sh` |
| `dimonich_mcp/` | Streamable-HTTP MCP-мост для оболочки Kai 9000 |
| `skills/dimonich/SKILL.md` | скилл операторского чата Kai |
| `cluster-checks.sh` | 4 проверки кластера перед включением воркера |
| `k8s-cluster-worker.yaml` | SA/RBAC/Deployment исполнителя |
| `k8s-networkpolicy.yaml` | egress-only политика (Redis, KFP, K8s API, DNS) |

## Запуск

### Пульт (Termux)

```bash
bash termux/install.sh
bash termux/tunnel.sh user@cluster-host          # Redis 6379 + Prometheus 9090
tmux new -s dimonich -c ~/NeuroAgent 'python -m Dimonich.termux_entry'
```

Метрики берутся из `~/.dimonich/metrics.json`, если файл есть; иначе —
из Prometheus на `127.0.0.1:9090`.

### Исполнитель (кластер)

```bash
kubectl -n ml-system create secret generic dimonich-worker \
  --from-literal=DIMONICH_REDIS_URL='redis://redis:6379/0' \
  --from-literal=KUBEFLOW_TOKEN='<sa-jwt-или-oidc-токен>'
kubectl apply -f k8s-cluster-worker.yaml
./cluster-checks.sh                              # шаг 1 блокирует остальные
```

### APK

```bash
python apk/sync_core.py                          # копии Dimonich/ и cluster/ в apk/
cd apk && buildozer android debug
```

Сборка на Linux-хосте: JDK 17, Android SDK/NDK (buildozer качает сам), ~15 GB.

### Оболочка Kai 9000 (MCP-мост)

Kai (`SimonSchubert/Kai`, Apache-2.0) подключается к Dimonich как к
внешнему Streamable-HTTP MCP-серверу — отдельным процессом, без смешивания
GPL- и Apache-кода. `_decide()` остаётся единственным источником решений.

```bash
bash termux/mcp-server.sh                        # старт в фоне, /health
# в Kai: Настройки → Инструменты → MCP-серверы → Добавить
#   имя: dimonich, URL: http://127.0.0.1:8765/mcp, заголовки: пусто
```

По умолчанию `dry_run=True` и очередь отключена; для боевой отправки:
`DIMONICH_MCP_ENABLE_ENQUEUE=1 DIMONICH_REDIS_URL=redis://127.0.0.1:6379/0
bash termux/mcp-server.sh` (нужен поднятый `termux/tunnel.sh`).
Сервер отдаёт `Mcp-Session-Id` на `initialize`, проверяет его в последующих
запросах (`404` на неизвестную сессию), поддерживает `DELETE /mcp`, batch и
stateless-режим без заголовка. Подробности —
[dimonich_mcp/README.md](../dimonich_mcp/README.md).

## Образ воркера

```bash
docker build -f cluster/Dockerfile.worker \
    -t ghcr.io/dimonich9580/dimonich-worker:1.0.0 .
```

Образ slim, non-root, без curl. Проверка K8s API из пода идёт через python stdlib.

## Переменные окружения

Их два набора, и это не опечатка — так в спеке:

**1. Поля `DimonichConfig`** — префикс `DIMONICH_`, регистр не важен,
незнакомые ключи игнорируются (`extra="ignore"`).

| Переменная | Дефолт |
|---|---|
| `DIMONICH_DRIFT_THRESHOLD` | `0.15` |
| `DIMONICH_HEALTH_THRESHOLD` | `70.0` |
| `DIMONICH_COST_LIMIT_PER_HOUR_USD` | `100.0` |
| `DIMONICH_MAX_RETRAIN_INTERVAL` | `6h` |
| `DIMONICH_MAX_ROLLBACK_INTERVAL` | `30m` |
| `DIMONICH_MIN_ACTION_INTERVAL` | `5m` |
| `DIMONICH_METRICS_TTL_SECONDS` | `300` |
| `DIMONICH_ROLLBACK_WINDOW` | `3` |
| `DIMONICH_CANARY_TRAFFIC_RATIO` | `0.05` |
| `DIMONICH_CANARY_DURATION_S` | `1800` |
| `DIMONICH_DRY_RUN` | `False` — `1` включает режим без исполнения |
| `DIMONICH_ALLOWED_ARCHITECTURES` | JSON-список архитектур |
| `DIMONICH_ARCH_COST_PER_1K` | JSON-словарь цен |
| `DIMONICH_STATE_PATH` | `~/.dimonich/state.json` (writable без root) |
| `DIMONICH_ALERT_WEBHOOK` | не задан |

**2. Прямые `os.environ` в точках входа** — мимо pydantic-settings:

| Переменная | Где читается |
|---|---|
| `DIMONICH_REDIS_URL` | `termux_entry.py`, `worker_entry.py` |
| `DIMONICH_CONSUMER` | `worker_entry.py` (в k8s — имя пода) |
| `DIMONICH_CLUSTER_ALERT_WEBHOOK` | `worker_entry.py` |
| `KUBEFLOW_URL`, `KUBEFLOW_TOKEN` | `worker_entry.py` → KFP retrain |
| `KUBE_API_URL` | `worker_entry.py` → `_k8s_scale` |
| `KSERVE_NAMESPACE`, `KSERVE_ISVC` | `worker_entry.py` → rollback |
| `SCALE_TARGET_KIND`, `SCALE_TARGET_NAME` | `worker_entry.py` → scale |

Единый регистр: все env-имена — верхний. pydantic-settings читает поля
без учёта регистра (`case_sensitive=False`), но `os.environ` на Linux
регистрозависим, а k8s инжектит имя из манифеста как есть. Смешанный регистр
в манифесте означал бы тихую потерю значения на кластере.

## Проверки

```bash
python smoke.py            # SMOKE OK — без Redis и кластера
python -m py_compile Dimonich/*.py cluster/*.py smoke.py
./cluster-checks.sh --only 2
```

`cluster-checks.sh`: шаг 1 — pydantic-settings 2.x (блокирующий), шаг 2 —
KFP API 200, шаг 3 — HPA против воркера (ветки A/B/C), шаг 4 — NetworkPolicy
и связность (PONG + 200 + 200).

## Платформенная заметка

`_LockedState` использует `fcntl.flock` на POSIX (Termux, кластер) и
`msvcrt.locking` на Windows — только чтобы смоук и юнит-прогон шли на
dev-машине. Поведение на целевых платформах не меняется.

## Совместимость состояния

`_migrate_legacy_state()` в `termux_entry.py` при старте копирует файлы из
устаревшего каталога состояния в `~/.dimonich`. Каталог под старым именем
сохранён намеренно: это точка отката на один релиз, и строка с ним — не
опечатка, а совместимость. Не переименовывать: пользователи с накопленным
`state.json`/`metrics.json` потеряют данные при обновлении.

## Точки отката

| Что | SHA | Смысл |
|---|---|---|
| merge-коммит | `756f90d` | Merge pull request #3 |
| ветка `dimonich` | `016c1a0` | последняя точка до merge, пошаговая история (gating → kind) |

Текущий `main` — `git log -1 --oneline origin/main` (двигается с каждым
документным коммитом, фиксировать его здесь смысла нет).

Ветку `dimonich` **не удалять** до зелёного `scripts/deploy.sh` на реальном
кластере. Тело merge-коммита не содержит пошаговой истории, поэтому ветка —
единственная точка отката без `git reflog`. Удалять после успешного прогона:

```bash
git push origin --delete dimonich
```

## Статус проверки

Проверено:

- CI на `main` (run #13): `py_compile + smoke`, `bash -n + yaml`,
  `docker build` + pydantic-settings 2.x в образе, `cluster-checks-kind`
- kind: манифест применяется (5 документов), RBAC валиден,
  шаг 3 — HPA нет (ветка A: `_k8s_scale` правит `Deployment.scale` напрямую)
- Windows: `termux_entry.main()` на msvcrt-пути, `_LockedState` (lock + reject)

Не проверено (нужна реальная среда):

- `cluster-checks.sh` шаги 2 и 4 — KFP API, Redis PING, KServe CRD (KUBECONFIG)
- push образа в ghcr — GHCR PAT
- Termux: `scripts/termux-smoke.sh` — путь `fcntl`
