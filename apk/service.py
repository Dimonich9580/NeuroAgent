"""Точка входа foreground-сервиса (без Kivy UI).

p4a запускает этот файл в отдельном процессе `:service`. Настройки берутся
из ~/.dimonich/apk.json — тот же файл, что пишет пульт. Дальше путь один:
Dimonich.termux_entry.main(), чтобы сервис и Termux вели себя одинаково.
"""

from __future__ import annotations

import asyncio
import json
import logging
import os
from pathlib import Path

CONFIG_PATH = Path.home() / ".dimonich" / "apk.json"


def _bootstrap_env() -> None:
    try:
        cfg = json.loads(CONFIG_PATH.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        cfg = {}
    url = (cfg.get("redis_url") or "").strip()
    if url and not os.environ.get("DIMONICH_REDIS_URL"):
        os.environ["DIMONICH_REDIS_URL"] = url
    if cfg.get("dry_run") and not os.environ.get("DIMONICH_DRY_RUN"):
        os.environ["DIMONICH_DRY_RUN"] = "1"


def main() -> None:
    logging.basicConfig(level=logging.INFO)
    _bootstrap_env()
    from Dimonich.termux_entry import main as agent_main

    asyncio.run(agent_main())


if __name__ == "__main__":
    main()
