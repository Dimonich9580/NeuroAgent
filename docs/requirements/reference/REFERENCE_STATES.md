# Reference States — Termux workflow

Reference UI base: **Termux terminal**. Kivy `apk/main.py` is a packaged variant,
not the baseline. Pièta fixed at `Dimonich9580/NeuroAgent`, rev `4300076`.

Workflow: install → tunnel → agent start → live log → manual actions → stop.

| # | Step | Trigger | Expected reference state |
|---|------|---------|--------------------------|
| 1 | Install | `bash termux/install.sh` | packages installed (`python`, `pip`, `numpy`, `git`, `openssh`, `tmux`, `termux-api`, build deps); `~/.dimonich/metrics.json` seeded; `termux-wake-lock` taken |
| 2 | Tunnel | `bash termux/tunnel.sh [user@cluster-host]` | SSH `-N` session with local forwards `6379→redis:6379`, `9090→prometheus:9090`; exit-on-forward-failure; keepalive on |
| 3 | Agent start | `tmux new -s dimonich -c ~/NeuroAgent 'python -m Dimonich.termux_entry'` | tmux session `dimonich` alive; agent process started from `Dimonich.termux_entry` |
| 4 | Live log | attach to the tmux session | streamed log inside `TerminalScreen` / tmux pane |
| 5 | Manual actions | `TerminalScreen.kt` fallback | ANSI rendering via `ShellExecutorTool`; commands can be issued manually |
| 6 | Stop | exit the agent / kill tmux session | session closed, wake-lock released |

## Reference anchors

- `termux/install.sh`, `termux/tunnel.sh` — present and verified.
- `Dimonich/` — `__init__.py`, `config.py`, `core.py`, `queue.py`, `README.md`, `termux_entry.py`.
- `app/src/main/java/com/neuroagent/ui/TerminalScreen.kt` — manual fallback.