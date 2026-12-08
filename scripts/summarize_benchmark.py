#!/usr/bin/env python3
import glob
import json
import os
import sys


def load_metrics(root_dir):
    results = {}
    for path in glob.glob(os.path.join(root_dir, "**", "*benchmarkData.json"), recursive=True):
        with open(path, "r", encoding="utf-8") as f:
            data = json.load(f)
        for bench in data.get("benchmarks", []):
            name = f"{bench.get('className', '').split('.')[-1]}.{bench.get('name', '')}"
            metrics = bench.get("metrics", {})
            sampled = bench.get("sampledMetrics", {})
            entry = results.setdefault(name, {})
            for k, v in metrics.items():
                entry[k] = v.get("median")
            for k, v in sampled.items():
                entry[f"{k}_p50"] = v.get("P50")
                entry[f"{k}_p90"] = v.get("P90")
                entry[f"{k}_p99"] = v.get("P99")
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
        lines.append("> 未找到 `benchmarkData.json`，请检查 Firebase Test Lab 输出目录。")
        print("\n".join(lines))
        return

    important_keys = [
        ("powerTotalUw", "总平均功耗 (mW)", 0.001, " mW"),
        ("energyTotalUws", "总能耗 (mJ)", 0.001, " mJ"),
        ("powerCategoryGpuUw", "GPU 功耗 (mW)", 0.001, " mW"),
        ("powerCategoryCpuBigUw", "CPU 大核功耗 (mW)", 0.001, " mW"),
        ("powerCategoryCpuMidUw", "CPU 中核功耗 (mW)", 0.001, " mW"),
        ("powerCategoryCpuLittleUw", "CPU 小核功耗 (mW)", 0.001, " mW"),
        ("powerCategoryDisplayUw", "屏幕功耗 (mW)", 0.001, " mW"),
        ("frameDurationCpuMs_p50", "帧耗时 P50 (ms)", 1.0, " ms"),
        ("frameDurationCpuMs_p90", "帧耗时 P90 (ms)", 1.0, " ms"),
        ("frameDurationCpuMs_p99", "帧耗时 P99 (ms)", 1.0, " ms"),
    ]

    for test_name in all_tests:
        b = base.get(test_name, {})
        c = cand.get(test_name, {})
        lines.append(f"## {test_name}")
        lines.append("")
        lines.append("| 指标 | Baseline (release-0.7) | Candidate (Latest) | 变化 |")
        lines.append("| --- | ---: | ---: | ---: |")
        for key, label, scale, unit in important_keys:
            bv = b.get(key)
            cv = c.get(key)
            if bv is None and cv is None:
                continue
            lines.append(f"| {label} | {fmt(bv, scale, unit)} | {fmt(cv, scale, unit)} | {delta_str(bv, cv)} |")
        lines.append("")

    print("\n".join(lines))


if __name__ == "__main__":
    main()
