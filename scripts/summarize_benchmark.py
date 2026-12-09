#!/usr/bin/env python3
"""Summarize Macrobenchmark JSON and AME_BENCH_STATS logcat metrics (/proc CPU, batterystats, gfxinfo)."""
import glob
import json
import os
import re
import statistics
import sys


def load_metrics(root_dir: str) -> dict:
    results = {}

    # 1. Macrobenchmark benchmarkData.json
    for path in glob.glob(os.path.join(root_dir, "**", "*benchmarkData.json"), recursive=True):
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
        for bench in data.get("benchmarks", []):
            short_name = bench.get("name", "")
            entry = results.setdefault(short_name, {})
            for k, v in bench.get("metrics", {}).items():
                entry[k] = v.get("median")
            for k, v in bench.get("sampledMetrics", {}).items():
                entry[f"{k}_p50"] = v.get("P50")
                entry[f"{k}_p90"] = v.get("P90")
                entry[f"{k}_p95"] = v.get("P95")
                entry[f"{k}_p99"] = v.get("P99")

    # 2. AME_BENCH_STATS JSON lines emitted to logcat (deduplicated by scenario + iteration)
    seen_iters = set()
    per_scenario_lists = {}
    for path in glob.glob(os.path.join(root_dir, "**", "*logcat*"), recursive=True):
        if os.path.isdir(path):
            continue
        with open(path, "r", encoding="utf-8", errors="ignore") as f:
            for line in f:
                if "AME_BENCH_STATS" not in line:
                    continue
                m = re.search(r"AME_BENCH_STATS\s*:\s*(\{.*\})", line)
                if not m:
                    continue
                try:
                    item = json.loads(m.group(1))
                except Exception:
                    continue
                scen = item.get("scenario")
                it = item.get("iteration")
                if not scen or (scen, it) in seen_iters:
                    continue
                seen_iters.add((scen, it))
                bucket = per_scenario_lists.setdefault(scen, {})
                for k in (
                    "procTotalCpuMs",
                    "procUtimeMs",
                    "procStimeMs",
                    "procCpuPercent",
                    "bsPowerMah",
                    "bsCpuTotalMs",
                    "bsAudioMs",
                    "bsWakelockMs",
                    "gfxTotalFrames",
                    "gfxJankyPct",
                ):
                    val = item.get(k)
                    if isinstance(val, (int, float)) and val >= 0:
                        bucket.setdefault(k, []).append(float(val))
                if "playbackActive" in item:
                    bucket.setdefault("playbackActive", []).append(1.0 if item["playbackActive"] else 0.0)

    for scen, bucket in per_scenario_lists.items():
        entry = results.setdefault(scen, {})
        for k, vals in bucket.items():
            if vals:
                entry[k] = statistics.median(vals)

    return results


def fmt(val, scale=1.0, unit=""):
    if val is None:
        return "N/A"
    return f"{val * scale:.2f}{unit}"


def delta_str(base, cand, lower_is_better=True):
    if base is None or cand is None or base == 0:
        return "N/A"
    pct = (cand - base) / abs(base) * 100.0
    sign = "+" if pct > 0 else ""
    good = (pct < 0) if lower_is_better else (pct > 0)
    mark = "🟢" if good else ("🔴" if abs(pct) >= 1.0 else "⚪")
    return f"{mark} {sign}{pct:.1f}%"


def main():
    if len(sys.argv) < 3:
        print("Usage: summarize_benchmark.py <baseline_dir> <candidate_dir>")
        sys.exit(1)

    base = load_metrics(sys.argv[1])
    cand = load_metrics(sys.argv[2])
    all_tests = sorted(set(base.keys()) | set(cand.keys()))

    lines = ["# Ame Player 云端真机功耗与性能对比报告", ""]
    if not all_tests:
        lines.append("> 未找到基准测试数据，请检查 Firebase Test Lab 输出目录。")
        print("\n".join(lines))
        return

    metric_specs = [
        ("procTotalCpuMs", "进程总 CPU 耗时 (/proc, ms)", 1.0, " ms", True),
        ("procUtimeMs", "进程用户态 CPU (utime, ms)", 1.0, " ms", True),
        ("procStimeMs", "进程内核态 CPU (stime, ms)", 1.0, " ms", True),
        ("procCpuPercent", "进程平均 CPU 占用率 (%)", 1.0, "%", True),
        ("bsCpuTotalMs", "UID CPU 总耗时 (batterystats, ms)", 1.0, " ms", True),
        ("bsPowerMah", "UID 估算耗电 (batterystats, mAh)", 1.0, " mAh", True),
        ("bsWakelockMs", "Partial Wakelock 时长 (ms)", 1.0, " ms", True),
        ("bsAudioMs", "音频硬件激活时长 (ms)", 1.0, " ms", False),
        ("frameDurationCpuMs_p50", "帧耗时 P50 (ms)", 1.0, " ms", True),
        ("frameDurationCpuMs_p90", "帧耗时 P90 (ms)", 1.0, " ms", True),
        ("frameDurationCpuMs_p95", "帧耗时 P95 (ms)", 1.0, " ms", True),
        ("frameDurationCpuMs_p99", "帧耗时 P99 (ms)", 1.0, " ms", True),
        ("frameOverrunMs_p90", "帧超时 P90 (ms)", 1.0, " ms", True),
        ("gfxJankyPct", "掉帧率 (gfxinfo, %)", 1.0, "%", True),
    ]

    for test_name in all_tests:
        b = base.get(test_name, {})
        c = cand.get(test_name, {})
        lines.append(f"## {test_name}")
        if "playbackActive" in b or "playbackActive" in c:
            b_play = "✅ 播放中" if (b.get("playbackActive") or 0) > 0 else "⚠️ 未触发播放"
            c_play = "✅ 播放中" if (c.get("playbackActive") or 0) > 0 else "⚠️ 未触发播放"
            lines.append(f"- 音频播放状态：Baseline `{b_play}` | Candidate `{c_play}`")
        lines.append("")
        lines.append("| 指标 | Baseline (release-0.7) | Candidate (Latest) | 变化 |")
        lines.append("| --- | ---: | ---: | ---: |")
        for key, label, scale, unit, lower_is_better in metric_specs:
            bv = b.get(key)
            cv = c.get(key)
            if bv is None and cv is None:
                continue
            lines.append(
                f"| {label} | {fmt(bv, scale, unit)} | {fmt(cv, scale, unit)} | {delta_str(bv, cv, lower_is_better)} |"
            )
        lines.append("")

    print("\n".join(lines))


if __name__ == "__main__":
    main()
