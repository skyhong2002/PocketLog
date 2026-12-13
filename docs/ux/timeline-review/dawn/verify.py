"""Recompute the blind review index from both original score tables per round."""

from decimal import Decimal
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parent
INDEX = (ROOT / "README.md").read_text(encoding="utf-8")
ENTRY = re.compile(r"^\| \[(\w+)\]\(blind/\1.md\) \| ([\d.]+) \| ([\d.]+) \| ([\d.]+) \|$", re.M)


def verify():
    entries = ENTRY.findall(INDEX)
    rounds = {p.stem for p in (ROOT / "blind").glob("*.md")} - {"brief"}
    if not entries or {row[0] for row in entries} != rounds or len(entries) != len(rounds):
        raise ValueError("Missing or duplicate review in index")
    for name, first, second, displayed in entries:
        raw = (ROOT / "blind" / f"{name}.md").read_text(encoding="utf-8")
        tables = re.split(r"^## 獨立評審 [AB]$", raw, flags=re.M)[1:]
        totals = []
        for table in tables:
            rows = [line.strip("|").split("|") for line in table.splitlines() if line.startswith("| S")]
            if [r[0].strip() for r in rows] != [f"S{i}" for i in range(1, 11)] or any(len(r) != 7 for r in rows):
                raise ValueError(f"{name} needs ten scenarios and six dimensions per reviewer")
            values = [Decimal(n.strip()) for row in rows for n in row[1:]]
            if any(not 0 <= n <= 10 or n * 10 != int(n * 10) for n in values):
                raise ValueError(f"Invalid score in {name}")
            totals.append(sum(values))
        if totals != [Decimal(first), Decimal(second)]:
            raise ValueError(f"Reviewer totals disagree in {name}")
        total = sum(totals)
        if abs(total / 120 - Decimal(displayed)) > Decimal("0.000005"):
            raise ValueError(f"Displayed average disagrees in {name}")
        print(name, total, "/ 120 =", total / 120, "達標" if total >= 1140 else "未達標")


if __name__ == "__main__":
    verify()
