#!/usr/bin/env bash
# Run the benchmark (README "Benchmark mode"): N repeats of the traditional workflow (A) and of
# RustQC (B) in an A/B/B/A order, one Nextflow run per slot, then the table.
#
#   bin/benchmark.sh --outdir results/bench [--repeats 3] [--start A|B] [-P benchmark,docker] [-- <nextflow args>]
#
# Order: repeat k is the pair "AB" (k odd) or "BA" (k even) when --start A, the reverse when
# --start B; so 4 repeats are A B | B A | A B | B A, and pods that start with different arms
# rotate it. Inputs are downloaded and md5-verified once into OUTDIR/inputs (the pinned URLs of
# conf/benchmark.config, or --bam-url/--gtf-url) and every slot reads the same files.
set -euo pipefail

repo="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
outdir=""; repeats=3; start=A; profile="benchmark,docker"; nxf="${NEXTFLOW:-nextflow}"
bam_url=""; gtf_url=""; bam_md5=""; gtf_md5=""; dry=0
nxf_args=()

while [[ $# -gt 0 ]]; do
  case "$1" in
    --outdir) outdir="$2"; shift 2 ;;
    --repeats) repeats="$2"; shift 2 ;;
    --start) start="$2"; shift 2 ;;
    -P|--profile) profile="$2"; shift 2 ;;
    --bam-url) bam_url="$2"; shift 2 ;;
    --gtf-url) gtf_url="$2"; shift 2 ;;
    --bam-md5) bam_md5="$2"; shift 2 ;;
    --gtf-md5) gtf_md5="$2"; shift 2 ;;
    --dry-run) dry=1; shift ;;
    --) shift; nxf_args=("$@"); break ;;
    -h|--help) sed -n '2,12p' "$0"; exit 0 ;;
    *) echo "unknown option: $1" >&2; exit 2 ;;
  esac
done
[[ -n "$outdir" ]] || { echo "--outdir is required" >&2; exit 2; }
[[ "$start" == A || "$start" == B ]] || { echo "--start must be A or B" >&2; exit 2; }
other=$([[ "$start" == A ]] && echo B || echo A)

# The slot order
order=()
for ((k = 1; k <= repeats; k++)); do
  if ((k % 2)); then order+=("$start" "$other"); else order+=("$other" "$start"); fi
done
arm_name() { [[ "$1" == A ]] && echo traditional || echo rustqc; }
echo "Order: ${order[*]}"
((dry)) && exit 0

mkdir -p "$outdir/inputs"
outdir="$(cd "$outdir" && pwd)"

# Defaults from the profile: read them with `nextflow config` so there is one source of truth
cfg() { "$nxf" config "$repo" -profile "$profile" -flat 2>/dev/null | sed -n "s/^params\.$1 = '\(.*\)'$/\1/p"; }
# The profile's md5 belongs to the profile's URL: with --bam-url/--gtf-url only --bam-md5/--gtf-md5 count
if [[ -z "$bam_url" ]]; then bam_url="$(cfg benchmark_bam_url)"; bam_md5="${bam_md5:-$(cfg benchmark_bam_md5)}"; fi
if [[ -z "$gtf_url" ]]; then gtf_url="$(cfg benchmark_gtf_url)"; gtf_md5="${gtf_md5:-$(cfg benchmark_gtf_md5)}"; fi
[[ -n "$bam_url" && -n "$gtf_url" ]] || { echo "no input URLs: use -P benchmark or --bam-url/--gtf-url" >&2; exit 2; }

fetch() { # url md5 -> path of the verified file
  local f="$outdir/inputs/$(basename "$1")"
  if [[ ! -s "$f.md5" || ! -s "$f" ]]; then
    (cd "$outdir/inputs" && python3 "$repo/bin/benchmark_fetch.py" "$1" "$(basename "$1")" "$2" >&2)
  elif [[ -n "$2" && "$(cut -d' ' -f1 "$f.md5")" != "$2" ]]; then
    echo "md5 of $f differs from $2" >&2; exit 1
  fi
  echo "$f"
}
bam="$(fetch "$bam_url" "$bam_md5")"; gtf="$(fetch "$gtf_url" "$gtf_md5")"
bam_sum="$(cut -d' ' -f1 "$bam.md5")"; gtf_sum="$(cut -d' ' -f1 "$gtf.md5")"

n=0
for slot in "${order[@]}"; do
  n=$((n + 1)); arm="$(arm_name "$slot")"; label="$(printf 'slot_%02d_%s' "$n" "$arm")"
  echo "=== $label: $(date -u +%FT%TZ) ==="
  "$nxf" run "$repo" --benchmark --benchmark_arm "$arm" \
    --bam "$bam" --gtf "$gtf" \
    -profile "$profile" --outdir "$outdir/$label" -w "$outdir/work/$label" \
    ${nxf_args[@]+"${nxf_args[@]}"}
  rm -rf "$outdir/work/$label"
done

rustqc_version="$( (rustqc -V) 2>/dev/null || echo unknown)"
cat > "$outdir/benchmark_params.json" <<JSON
{
  "order": "${order[*]}",
  "A": "traditional (nf-core/rnaseq tools, this repo's modules)",
  "B": "rustqc rna",
  "repo_commit": "$(git -C "$repo" rev-parse HEAD 2>/dev/null || echo unknown)",
  "nextflow": "$("$nxf" -v 2>/dev/null | tail -1)",
  "profile": "$profile",
  "rustqc_version": "$rustqc_version",
  "bam_url": "$bam_url", "bam_md5": "$bam_sum",
  "gtf_url": "$gtf_url", "gtf_md5": "$gtf_sum",
  "started_with": "$start"
}
JSON
python3 "$repo/bin/benchmark_report.py" --dir "$outdir" --params "$outdir/benchmark_params.json"
