"""Извлекает код проекта Dimonich из Dimonich.md в файлы репозитория.

Dimonich.md — источник истины: секции 4.1–4.7 содержат файлы целиком.
Скрипт режет по номерам строк и убирает markdown-артефакты (```python, python,
bash), которые в спеке стоят без закрывающих fences.

Запуск из корня проекта:  python scripts/extract_dimonich_md.py
"""

from __future__ import annotations

import pathlib
import re
import sys

REPO = pathlib.Path(__file__).resolve().parent.parent
MD = REPO / "Dimonich.md"

# Секции ищутся по заголовку, а не по номеру строки: хардкод диапазонов
# молча протухал, когда спека менялась (спека выросла на 31 строку —
# диапазоны остались прежними, и гейт `git diff --exit-code` краснел).
HEADING = re.compile(r"^#{0,3}\s*4\.(\d+)\s+`?([\w./\\-]+)`?\s*$")
# Любой markdown-заголовок уровня 2–4 или нумерованный раздел («5. Запуск»)
# вне кода — конец секции. Уровень 1 намеренно исключён: python-комментарии
# вида «# core.py — финал» иначе рвут секцию на первой строке.
SECTION_BREAK = re.compile(r"^(?:#{2,4}\s|\d+\.\s+[^\W\d_])")

FENCE = {"```", "```python", "```bash", "python", "bash", "text"}

# Спека уже названа Dimonich/, репозиторий на время переименования может
# жить ещё в каталоге под старым именем. Резолвим фактическим наличием каталога.
# Кортеж хранит историческое имя каталога: по нему находим файлы, если
# рабочее дерево ещё не переименовано.
RENAMED = ("kai9000", "Dimonich")


def resolve_target(rel: str) -> pathlib.Path:
    head, _, tail = rel.partition("/")
    if head in RENAMED and not (REPO / head).is_dir():
        other = RENAMED[1] if head == RENAMED[0] else RENAMED[0]
        if (REPO / other).is_dir():
            return REPO / other / tail
    return REPO / rel


def extract(lines: list[str]) -> dict[str, list[str]]:
    marks: list[tuple[str, int]] = []
    for idx, line in enumerate(lines):
        m = HEADING.match(line)
        if m:
            marks.append((m.group(2), idx))

    sections: dict[str, list[str]] = {}
    for pos, (rel, start) in enumerate(marks):
        stop = marks[pos + 1][1] if pos + 1 < len(marks) else len(lines)
        body: list[str] = []
        for line in lines[start + 1:stop]:
            if SECTION_BREAK.match(line):
                break
            if line.strip() in FENCE:
                continue
            body.append(line)
        # Заголовок секции отделён от кода пустой строкой и fence-строкой:
        # без среза ведущих пустых «identical» никогда не наступает на 1 строку.
        while body and not body[0].strip():
            body.pop(0)
        while body and not body[-1].strip():
            body.pop()
        sections[rel] = body
    return sections


def dump(lines: list[str]) -> str:
    return "\n".join(lines) + "\n"


def main(argv: list[str]) -> int:
    check = "--check" in argv
    lines = MD.read_text(encoding="utf-8").splitlines()
    sections = extract(lines)
    if not sections:
        print("no sections matched — спека сменила формат заголовков")
        return 1

    drift = 0
    for rel, body in sections.items():
        target = resolve_target(rel)
        rendered = dump(body)
        current = target.read_text(encoding="utf-8") if target.exists() else None
        if current == rendered:
            status = "identical"
        elif current is None:
            status = "missing"
            drift += 1
        else:
            status = "DRIFT"
            drift += 1
        if check:
            print(f"{rel:30} -> {target.relative_to(REPO)}  {status} ({len(body)} lines)")
            continue
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(rendered, encoding="utf-8")
        print(f"wrote {target.relative_to(REPO)}: {len(body)} lines  ({status})")

    if check and drift:
        print(f"drift: {drift} file(s) — спека и репозиторий разошлись")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
