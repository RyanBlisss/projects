#!/usr/bin/env python3
"""Matches Flatline's violation history to FlatlineProbe's scenario windows.

    python3 scripts/flatline_report.py [--server ~/projekty/flatline-server] [--tail 3000]

Reads run/flatline-probe/timeline.tsv (written by the probe) and a *copy* of Flatline's sqlite history
(plugins/Flatline/data/history.v1.db plus its -wal/-shm), so the running server's files are never touched.
A violation belongs to a scenario if it happened between its begin and end + --tail ms (late flags from
buffers and transaction round trips). Writes run/flatline-probe/report.md and prints it.
"""
import argparse
import os
import shutil
import sqlite3
import tempfile
from collections import defaultdict
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent


def load_timeline(path):
    scenarios = []
    for line in path.read_text().splitlines():
        if not line or line.startswith("#"):
            continue
        parts = line.split("\t")
        if len(parts) >= 3:
            scenarios.append((parts[0], int(parts[1]), int(parts[2])))
    return scenarios


def load_violations(server, since_ms):
    data = Path(server).expanduser() / "plugins" / "Flatline" / "data"
    with tempfile.TemporaryDirectory() as tmp:
        for name in ("history.v1.db", "history.v1.db-wal", "history.v1.db-shm"):
            if (data / name).exists():
                shutil.copy2(data / name, Path(tmp) / name)
        db = sqlite3.connect(Path(tmp) / "history.v1.db")
        checks = {row[0]: row[1] or row[2] for row in db.execute("select check_id, display, stable_key from flatline_checks")}
        rows = db.execute(
            "select occurred_at, check_id, vl, verbose from flatline_violations where occurred_at >= ? order by occurred_at",
            (since_ms,)).fetchall()
        db.close()
    out = []
    for at, check_id, vl, verbose in rows:
        if isinstance(verbose, bytes):
            verbose = verbose.decode("utf-8", "replace")
        out.append((at, checks.get(check_id, f"#{check_id}"), vl, (verbose or "").strip()))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--server", default="~/projekty/flatline-server")
    ap.add_argument("--tail", type=int, default=3000, help="ms after a scenario's end that still count for it")
    args = ap.parse_args()

    probe_dir = HERE / "run" / "flatline-probe"
    scenarios = load_timeline(probe_dir / "timeline.tsv")
    if not scenarios:
        raise SystemExit("no scenarios in timeline.tsv — run ./gradlew runClient -PflatlineProbe first")
    # Flatline turns its violation history off for the rest of the boot if it loses its DB lease (e.g. the
    # machine slept): then "clean" would just mean "not recorded". Refuse to report in that case.
    log = Path(args.server).expanduser() / "logs" / "latest.log"
    if log.exists() and "disabling persistence for this boot" in log.read_text(errors="replace"):
        raise SystemExit("Flatline disabled its violation history this boot (lost DB ownership) — restart the server and rerun the probe")
    violations = load_violations(args.server, scenarios[0][1] - 1000)

    hits = defaultdict(lambda: defaultdict(list))  # scenario -> check -> [(vl, verbose)]
    unmatched = 0
    for at, check, vl, verbose in violations:
        owner = next((name for name, begin, end in scenarios if begin <= at <= end + args.tail), None)
        if owner is None:
            unmatched += 1
            continue
        hits[owner][check].append((vl, verbose))

    lines = ["# Flatline probe report", "",
             "| Scenario | Result | Checks (flags, max VL) |", "|---|---|---|"]
    for name, begin, end in scenarios:
        flagged = hits.get(name, {})
        if not flagged:
            lines.append(f"| {name} | **clean** | |")
            continue
        summary = ", ".join(f"{check} ×{len(v)} (≤{max(x[0] for x in v):.1f})"
                            for check, v in sorted(flagged.items(), key=lambda kv: -len(kv[1])))
        lines.append(f"| {name} | flagged | {summary} |")
    lines += ["", f"{len(violations)} violations since the probe started, {unmatched} outside any scenario window.", ""]
    lines.append("## Sample verbose per check")
    for name, _, _ in scenarios:
        for check, v in hits.get(name, {}).items():
            sample = next((x[1] for x in v if x[1]), "")
            lines.append(f"- **{name} / {check}**: {sample[:160]}")
    report = "\n".join(lines) + "\n"
    (probe_dir / "report.md").write_text(report)
    print(report)


if __name__ == "__main__":
    main()
