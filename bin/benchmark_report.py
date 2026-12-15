#!/usr/bin/env python3
"""Turn the Nextflow execution traces of a benchmark into the RustQC docs table + CSV + JSON.

Usage: benchmark_report.py --dir BENCH_DIR [--out OUT_DIR] [--params params.json]

BENCH_DIR holds one or more runs, each a normal Nextflow outdir with
pipeline_info/execution_trace_*.txt. A run directory called slot_<NN>_<arm> (written by
bin/benchmark.sh) is one slot of the A/B/B/A order; any other directory is a single run
that may hold both arms (the smoke test). The arm of a task comes from its process name:
RUSTQC_RNA is RustQC, every step in STEPS is the traditional workflow, the rest is setup and is
not counted. Times come from the trace: wall = realtime, CPU time = realtime * %cpu / 100,
peak RSS = peak_rss. Only the Python standard library is used.

Writes OUT_DIR/benchmark_table.md, benchmark_runs.csv (one row per task),
benchmark_summary.csv (min/median/max per step and arm) and benchmark.json.
"""
import argparse
import csv
import glob
import json
import os
import platform
import re
import statistics
import sys

# Steps of the docs table (RustQC docs/src/content/docs/rna/benchmark-details.mdx), in its
# order: process name -> row label. Anything else is setup (download, gunzip, setup index).
STEPS = [
    ("SAMTOOLS_INDEX_TRAD", "samtools index"),
    ("SAMTOOLS_IDXSTATS", "samtools idxstats"),
    ("SAMTOOLS_FLAGSTAT", "samtools flagstat"),
    ("SAMTOOLS_STATS", "samtools stats"),
    ("SAMTOOLS_SORT_QUALIMAP", "samtools sort (for Qualimap)"),
    ("GTF2BED", "GTF -> BED conversion"),
    ("SUBREAD_FEATURECOUNTS", "featureCounts"),
    ("RSEQC_INFEREXPERIMENT", "infer_experiment (RSeQC)"),
    ("RSEQC_INNERDISTANCE", "inner_distance (RSeQC)"),
    ("RSEQC_BAMSTAT", "bam_stat (RSeQC)"),
    ("RSEQC_JUNCTIONANNOTATION", "junction_annotation (RSeQC)"),
    ("RSEQC_JUNCTIONSATURATION", "junction_saturation (RSeQC)"),
    ("RSEQC_READDISTRIBUTION", "read_distribution (RSeQC)"),
    ("RSEQC_READDUPLICATION", "read_duplication (RSeQC)"),
    ("RSEQC_TIN", "TIN (RSeQC tin.py)"),
    ("QUALIMAP_RNASEQ", "Qualimap rnaseq"),
    ("DUPRADAR", "dupRadar"),
    ("PRESEQ_LCEXTRAP", "preseq lc_extrap"),
]
STEP_LABEL = dict(STEPS)
RUSTQC = "RUSTQC_RNA"
TRAD, RQC = "traditional", "rustqc"

_DUR = re.compile(r"([\d.]+)\s*(ms|d|h|m|s)\b")
_MEM = re.compile(r"^([\d.]+)\s*([KMGT]?B)?$", re.I)


def parse_seconds(value):
    """Raw trace (milliseconds as a number) or human format ('1h 2m 3.5s', '523ms')."""
    value = (value or "").strip()
    if value in ("", "-"):
        return None
    if re.fullmatch(r"[\d.]+", value):
        return float(value) / 1000.0
    unit = {"ms": 0.001, "s": 1, "m": 60, "h": 3600, "d": 86400}
    parts = _DUR.findall(value)
    return sum(float(n) * unit[u] for n, u in parts) if parts else None


def parse_bytes(value):
    value = (value or "").strip()
    if value in ("", "-"):
        return None
    m = _MEM.match(value)
    if not m:
        return None
    mult = {"B": 1, "KB": 1024, "MB": 1024**2, "GB": 1024**3, "TB": 1024**4, None: 1}
    return float(m.group(1)) * mult[(m.group(2) or "").upper() or None]


def parse_pct(value):
    value = (value or "").strip().rstrip("%")
    try:
        return float(value)
    except ValueError:
        return None


def fmt_dur(sec):
    if sec is None:
        return "--"
    sec = int(round(sec))
    h, rem = divmod(sec, 3600)
    m, s = divmod(rem, 60)
    if h:
        return f"{h}h {m}m {s}s"
    if m:
        return f"{m}m {s}s"
    return f"{s}s"


def fmt_gb(b):
    return "--" if b is None else f"{b / 1024**3:.1f} GB"


def read_runs(bench_dir):
    """One record per finished task of every trace under bench_dir."""
    # pipeline_info/execution_trace_*.txt of a normal run; meta/trace.csv is where nf-test
    # redirects the trace (it overrides trace.file), same columns and tab-separated
    traces = sorted(
        glob.glob(os.path.join(bench_dir, "**", "execution_trace_*.txt"), recursive=True)
        + glob.glob(os.path.join(bench_dir, "**", "meta", "trace.csv"), recursive=True)
    )
    if not traces:
        sys.exit(f"benchmark_report: no execution_trace_*.txt or meta/trace.csv under {bench_dir}")
    rows, slot_names = [], {}
    for path in traces:
        rel = os.path.relpath(path, bench_dir).split(os.sep)
        m = re.match(r"slot_(\d+)_", rel[0]) if len(rel) > 2 else None
        slot = int(m.group(1)) if m else 0
        slot_names[slot] = rel[0] if m else "run"
        with open(path, newline="") as fh:
            for r in csv.DictReader(fh, delimiter="\t"):
                proc = (r.get("process") or r.get("name") or "").split(" (")[0].split(":")[-1]
                wall = parse_seconds(r.get("realtime"))
                cpu_pct = parse_pct(r.get("%cpu"))
                arm = RQC if proc == RUSTQC else TRAD if proc in STEP_LABEL else "setup"
                rows.append(
                    {
                        "slot": slot,
                        "arm": arm,
                        "process": proc,
                        "step": "RustQC (all outputs, single pass)" if arm == RQC else STEP_LABEL.get(proc, proc),
                        "tag": r.get("tag") or "",
                        "status": r.get("status") or "",
                        "exit": r.get("exit") or "",
                        "cpus": r.get("cpus") or "",
                        "wall_s": wall,
                        "cpu_s": None if wall is None or cpu_pct is None else wall * cpu_pct / 100.0,
                        "cpu_pct": cpu_pct,
                        "peak_rss_b": parse_bytes(r.get("peak_rss")),
                        "duration_s": parse_seconds(r.get("duration")),
                        "cpu_model": r.get("cpu_model") or "",
                    }
                )
    return rows


def stats(values):
    values = [v for v in values if v is not None]
    if not values:
        return None
    return {"min": min(values), "median": statistics.median(values), "max": max(values), "n": len(values)}


def summarise(rows):
    """Per-run totals and per-step statistics for each arm (only COMPLETED tasks count)."""
    ok = [r for r in rows if r["arm"] != "setup" and r["status"] == "COMPLETED" and r["wall_s"] is not None]
    summary = {}
    for arm in (TRAD, RQC):
        arm_rows = [r for r in ok if r["arm"] == arm]
        slots = sorted({r["slot"] for r in arm_rows})
        runs = []
        for s in slots:
            rr = [r for r in arm_rows if r["slot"] == s]
            runs.append(
                {
                    "slot": s,
                    "steps": len(rr),
                    "wall_s": sum(r["wall_s"] for r in rr),
                    "cpu_s": sum(r["cpu_s"] or 0 for r in rr),
                    "peak_rss_b": max((r["peak_rss_b"] or 0) for r in rr),
                }
            )
        per_step = {}
        for proc in ([p for p, _ in STEPS] if arm == TRAD else [RUSTQC]):
            sr = [r for r in arm_rows if r["process"] == proc]
            if sr:
                per_step[proc] = {
                    "step": sr[0]["step"],
                    "wall_s": stats([r["wall_s"] for r in sr]),
                    "cpu_s": stats([r["cpu_s"] for r in sr]),
                    "peak_rss_b": stats([r["peak_rss_b"] for r in sr]),
                    "cpus": sr[0]["cpus"],
                }
        summary[arm] = {
            "runs": runs,
            "total_wall_s": stats([r["wall_s"] for r in runs]),
            "total_cpu_s": stats([r["cpu_s"] for r in runs]),
            "max_peak_rss_b": stats([r["peak_rss_b"] for r in runs]),
            "steps": per_step,
        }
    return summary


def environment():
    env = {"platform": platform.platform(), "python": platform.python_version()}
    try:
        with open("/proc/cpuinfo") as fh:
            txt = fh.read()
        models = re.findall(r"^model name\s*:\s*(.+)$", txt, re.M)
        env["cpu_model"] = models[0] if models else None
        env["logical_cpus"] = len(re.findall(r"^processor\s*:", txt, re.M)) or os.cpu_count()
    except OSError:
        env["cpu_model"], env["logical_cpus"] = platform.processor() or None, os.cpu_count()
    try:
        env["cpus_available_to_process"] = len(os.sched_getaffinity(0))
    except AttributeError:
        pass
    try:
        with open("/proc/meminfo") as fh:
            env["mem_total_gb"] = round(int(re.search(r"MemTotal:\s+(\d+)", fh.read()).group(1)) / 1024**2, 1)
    except (OSError, AttributeError):
        env["mem_total_gb"] = None
    # cgroup limits (what a Kubernetes pod really gets)
    for key, path in (("cgroup_cpu_max", "/sys/fs/cgroup/cpu.max"), ("cgroup_memory_max", "/sys/fs/cgroup/memory.max")):
        try:
            with open(path) as fh:
                env[key] = fh.read().strip()
        except OSError:
            pass
    return env


def cell(s, fmt):
    if not s:
        return "--"
    if s["n"] == 1:
        return fmt(s["median"])
    return f"{fmt(s['median'])} ({fmt(s['min'])} - {fmt(s['max'])})"


def build_markdown(summary, env, params, rows):
    t, r = summary[TRAD], summary[RQC]
    n_t, n_r = len(t["runs"]), len(r["runs"])
    out = ["# Benchmark: traditional workflow vs RustQC", ""]
    out.append(f"Runs: {n_t} traditional, {n_r} RustQC. Cells are median (min - max) over runs; one run shows the value only.")
    out.append("Wall = Nextflow trace `realtime`; the sequential total sums the steps, as in the RustQC docs.")
    out.append("")
    out += ["| Step | Traditional workflow | RustQC |", "| ---- | -------------------: | -----: |"]
    for proc, label in STEPS:
        s = t["steps"].get(proc)
        out.append(f"| {label} | {cell(s['wall_s'], fmt_dur) if s else '--'} | -- |")
    out.append(f"| **All outputs, single pass** | -- | **{cell(r['total_wall_s'], fmt_dur)}** |")
    out.append(f"| **Sequential total** | **{cell(t['total_wall_s'], fmt_dur)}** | **{cell(r['total_wall_s'], fmt_dur)}** |")
    out.append("")
    out += ["| Totals | Traditional workflow | RustQC |", "| ------ | -------------------: | -----: |"]
    out.append(f"| CPU time (sum of steps) | {cell(t['total_cpu_s'], fmt_dur)} | {cell(r['total_cpu_s'], fmt_dur)} |")
    tw, rw = (t["total_wall_s"] or {}).get("median"), (r["total_wall_s"] or {}).get("median")
    tc, rc = (t["total_cpu_s"] or {}).get("median"), (r["total_cpu_s"] or {}).get("median")
    if rc:
        avg = 100.0 * rc / rw if rw else None
        out.append(f"| Average CPU utilisation (RustQC) | -- | {avg:.1f}% |" if avg else "")
    out.append(f"| Peak RSS (largest step) | {cell(t['max_peak_rss_b'], fmt_gb)} | {cell(r['max_peak_rss_b'], fmt_gb)} |")
    if tw and rw:
        out.append(f"| Speedup (median sequential total / RustQC) | {tw / rw:.1f}x | |")
    out.append("")
    out += ["## Per-step resources (median over runs)", "", "| Step | CPUs | Wall | CPU time | Peak RSS |", "| ---- | ---: | ---: | -------: | -------: |"]
    for proc, s in list(t["steps"].items()) + list(r["steps"].items()):
        out.append(
            f"| {s['step']} | {s['cpus'] or '--'} | {fmt_dur((s['wall_s'] or {}).get('median'))} | "
            f"{fmt_dur((s['cpu_s'] or {}).get('median'))} | {fmt_gb((s['peak_rss_b'] or {}).get('median'))} |"
        )
    out += ["", "## Runs (order of execution)", "", "| Slot | Arm | Steps | Wall | CPU time | Peak RSS |", "| ---: | --- | ---: | ---: | ---: | ---: |"]
    for arm in (TRAD, RQC):
        for run in summary[arm]["runs"]:
            out.append(f"| {run['slot']} | {arm} | {run['steps']} | {fmt_dur(run['wall_s'])} | {fmt_dur(run['cpu_s'])} | {fmt_gb(run['peak_rss_b'])} |")
    failed = [r_ for r_ in rows if r_["arm"] != "setup" and r_["status"] != "COMPLETED"]
    if failed:
        out += ["", f"**{len(failed)} benchmarked task(s) did not complete and are excluded: " + ", ".join(sorted({f['process'] for f in failed})) + ".**"]
    out += ["", "## Environment", ""]
    for k, v in env.items():
        out.append(f"- {k}: {v}")
    for k, v in (params or {}).items():
        out.append(f"- {k}: {v}")
    return "\n".join(l for l in out if l is not None) + "\n"


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--dir", required=True, help="directory with the run directories")
    ap.add_argument("--out", help="output directory (default: --dir)")
    ap.add_argument("--params", help="JSON file with run parameters (written into the outputs)")
    a = ap.parse_args()
    out_dir = a.out or a.dir
    os.makedirs(out_dir, exist_ok=True)
    params = json.load(open(a.params)) if a.params else {}
    rows = read_runs(a.dir)
    summary = summarise(rows)
    env = environment()
    task_cpus = sorted({r["cpu_model"] for r in rows if r["cpu_model"] and r["cpu_model"] != "-"})
    if task_cpus:
        env["cpu_model_of_tasks"] = "; ".join(task_cpus)

    cols = ["slot", "arm", "process", "step", "tag", "status", "exit", "cpus", "wall_s", "cpu_s", "cpu_pct", "peak_rss_b", "duration_s"]
    with open(os.path.join(out_dir, "benchmark_runs.csv"), "w", newline="") as fh:
        w = csv.DictWriter(fh, fieldnames=cols)
        w.writeheader()
        for r in rows:
            w.writerow({c: ("" if r[c] is None else (round(r[c], 3) if isinstance(r[c], float) else r[c])) for c in cols})
    with open(os.path.join(out_dir, "benchmark_summary.csv"), "w", newline="") as fh:
        w = csv.writer(fh)
        w.writerow(["arm", "step", "metric", "n", "min", "median", "max"])
        for arm in (TRAD, RQC):
            items = [("TOTAL", {"wall_s": summary[arm]["total_wall_s"], "cpu_s": summary[arm]["total_cpu_s"], "peak_rss_b": summary[arm]["max_peak_rss_b"]})]
            items += [(s["step"], s) for s in summary[arm]["steps"].values()]
            for step, s in items:
                for metric in ("wall_s", "cpu_s", "peak_rss_b"):
                    st = s.get(metric)
                    if st:
                        w.writerow([arm, step, metric, st["n"], round(st["min"], 3), round(st["median"], 3), round(st["max"], 3)])
    with open(os.path.join(out_dir, "benchmark.json"), "w") as fh:
        json.dump({"environment": env, "parameters": params, "summary": summary, "tasks": rows}, fh, indent=2)
    md = build_markdown(summary, env, params, rows)
    with open(os.path.join(out_dir, "benchmark_table.md"), "w") as fh:
        fh.write(md)
    print(md)


if __name__ == "__main__":
    main()
