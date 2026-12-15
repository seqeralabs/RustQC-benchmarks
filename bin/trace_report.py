#!/usr/bin/env python3
"""Per-process runtime, CPU and peak memory of a full-size run, from Nextflow's trace.

    trace_report.py <outdir> [--trace FILE]

Reads <outdir>/pipeline_info/execution_trace*.txt (conf/fullsize.config makes it raw: ms and bytes), prints a markdown table and writes it to <outdir>/report/resources.md; if
<outdir>/report/comparison.md exists, the table is appended to it (replacing an earlier one),
so the report shows speed and memory next to the verdict. RustQC and the upstream tools are
separate groups. Run it after the run: the trace file is only complete then. Standard library only.
"""
import argparse
import csv
import re
import sys
from collections import defaultdict
from pathlib import Path

MARK = "## Resources (Nextflow trace)"


def num(v):
    m = re.match(r"\s*(-?\d+(?:\.\d+)?)", v or "")
    return float(m.group(1)) if m else None


def dur(ms):
    if ms is None:
        return "-"
    s = int(round(ms / 1000))
    h, r = divmod(s, 3600)
    m, s = divmod(r, 60)
    return f"{h}h {m:02d}m {s:02d}s" if h else f"{m}m {s:02d}s" if m else f"{s}s"


def gb(b):
    return "-" if b is None else f"{b / 2**30:.2f} GB"


def group(process):
    short = process.split(":")[-1]
    if short == "RUSTQC_RNA":
        return "RustQC"
    if "ALIGN_MARKDUP" in process or short.startswith(("STAR_", "PICARD")):
        return "Alignment (not compared)"
    if short in ("FULLSIZE_COMPARE", "FULLSIZE_VERDICT"):
        return "Comparison"
    return "Upstream"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("outdir")
    ap.add_argument("--trace")
    a = ap.parse_args()
    out = Path(a.outdir)
    trace = Path(a.trace) if a.trace else next(iter(sorted((out / "pipeline_info").glob("execution_trace*.txt"))), out / "pipeline_info" / "execution_trace.txt")
    if not trace.is_file():
        sys.exit(f"no trace file {trace}")
    rows = defaultdict(list)
    for r in csv.DictReader(trace.open(), delimiter="\t"):
        if r.get("status") not in ("COMPLETED", "CACHED"):
            continue
        if r.get("status") == "CACHED":
            continue  # a resumed task has no measurement of this run
        rows[r["process"]].append(r)
    lines = [MARK, "",
             "Per process, over its tasks of this run (cached tasks are not measured). Wall time is the task's "
             "`realtime`; CPUs used = `%cpu` / 100; peak memory is `peak_rss` (the largest task).", "",
             "| Group | Process | Tasks | Wall time | CPUs requested | CPUs used (avg) | Peak memory (RSS) | Memory requested |",
             "| --- | --- | --- | --- | --- | --- | --- | --- |"]
    for proc in sorted(rows, key=lambda p: (group(p), p)):
        t = rows[proc]
        rt = [num(x["realtime"]) for x in t if num(x["realtime"]) is not None]
        cpu = [num(x["%cpu"]) for x in t if num(x["%cpu"]) is not None]
        rss = [num(x["peak_rss"]) for x in t if num(x["peak_rss"]) is not None]
        lines.append("| {} | {} | {} | {} | {} | {} | {} | {} |".format(
            group(proc), proc.split(":")[-1], len(t), dur(max(rt)) if rt else "-", t[0].get("cpus", "-"),
            f"{sum(cpu) / len(cpu) / 100:.1f}" if cpu else "-", gb(max(rss)) if rss else "-",
            gb(num(t[0].get("memory")))))
    table = "\n".join(lines) + "\n"
    print(table)
    rep = out / "report"
    rep.mkdir(parents=True, exist_ok=True)
    (rep / "resources.md").write_text(table)
    cmp_md = rep / "comparison.md"
    if cmp_md.is_file():
        text = cmp_md.read_text()
        text = text.split(MARK)[0].rstrip("\n") + "\n\n" + table
        cmp_md.write_text(text)


if __name__ == "__main__":
    main()
