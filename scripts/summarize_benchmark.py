#!/usr/bin/env python3
"""Summarize Macrobenchmark JSON, /proc/<pid>/stat CPU JSON, dumpsys batterystats, and gfxinfo."""
import glob
import json
import os
import re
import statistics
import sys


def parse_duration_ms(text: str) -> float:
    """Parse Android dumpsys duration strings like '1m 2s 345ms' or '24s 120ms' or '512ms' into ms."""
    total = 0.0
    for val, unit in re.findall(r"(\d+(?:\.\d+)?)\s*(h|m|s|ms)\b", text):
        v = float(val)
        if unit == "h":
            total += v * 3_600_000.0
        elif unit == "m":
            total += v * 60_000.0
        elif unit == "s":
            total += v * 1_000.0
        elif unit == "ms":
            total += v
    return total


def parse_batterystats_txt(path: str) -> dict:
    with open(path, "r", encoding="utf-8", errors="ignore") as f:
        text = f.read()

    out = {}
    # Estimated power use: e.g. "Uid u0a312: 0.412 ( cpu=0.21 audio=0.11 ... )"
    m_mah = re.search(r"Uid\s+u\d+a\d+\s*:\s*([0-9]+(?:\.[0-9]+)?)\s*\(", text)
    if m_mah:
        out["bs_power_mah"] = float(m_mah.group(1))

    # Total cpu time: u=1s 234ms s=567ms  OR  CPU: 1s 234ms usr + 567ms krn
    m_cpu = re.search(r"Total cpu time:\s*u=([^\n]+?)\s+s=([^\n]+)", text)
    if m_cpu:
        u_ms = parse_duration_ms(m_cpu.group(1))
        s_ms = parse_duration_ms(m_cpu.group(2))
        out["bs_cpu_user_ms"] = u_ms
        out["bs_cpu_sys_ms"] = s_ms
        out["bs_cpu_total_ms"] = u_ms + s_ms
    else:
        m_cpu2 = re.search(r"CPU:\s*([^\n+]+?)\s+usr\s*\+\s*([^\n]+?)\s+krn", text)
        if m_cpu2:
            u_ms = parse_duration_ms(m_cpu2.group(1))
            s_ms = parse_duration_ms(m_cpu2.group(2))
            out["bs_cpu_user_ms"] = u_ms
            out["bs_cpu_sys_ms"] = s_ms
            out["bs_cpu_total_ms"] = u_ms + s_ms

    # Audio active time: "Audio: 25s 120ms realtime"
    m_audio = re.search(r"^\s*Audio:\s*([^\n]+?)\s+realtime", text, re.MULTILINE)
    if m_audio:
        out["bs_audio_ms"] = parse_duration_ms(m_audio.group(1))

    # Partial wake lock total: "Total wake lock time: 25s 100ms" or sum of "Wake lock ...: Xms partial"
    m_wl_total = re.search(r"Total wake lock time:\s*([^\n]+)", text)
    if m_wl_total:
        out["bs_wakelock_ms"] = parse_duration_ms(m_wl_total.group(1))
    else:
        wl_matches = re.findall(r"Wake lock [^:]+:\s*([^\n]+?)\s+partial", text)
        if wl_matches:
            out["bs_wakelock_ms"] = sum(parse_duration_ms(x) for x in wl_matches)

    return out


def parse_gfxinfo_txt(path: str) -> dict:
    with open(path, "r", encoding="utf-8", errors="ignore") as f:
        text = f.read()

    out = {}
    m_total = re.search(r"Total frames rendered:\s*(\d+)", text)
    if m_total:
        out["gfx_total_frames"] = float(m_total.group(1))
    m_janky = re.search(r"Janky frames:\s*\d+\s*\(([0-9.]+)%\)", text)
    if m_janky:
        out["gfx_janky_pct"] = float(m_janky.group(1))
    return out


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

    # 2. Custom /proc/<pid>/stat JSON + batterystats + gfxinfo per scenario/iter
    per_scenario_lists = {}
    for path in glob.glob(os.path.join(root_dir, "**", "power_stats_*.json"), recursive=True):
        try:
            with open(path, "r", encoding="utf-8") as f:
                item = json.load(f)
        except Exception:
            continue
        scen = item.get("scenario")
        if not scen:
            continue
        bucket = per_scenario_lists.setdefault(scen, {})
        for k in ("procTotalCpuMs", "procUtimeMs", "procStimeMs", "procCpuPercent"):
            val = item.get(k)
            if isinstance(val, (int, float)) and val >= 0:
                bucket.setdefault(k, []).append(float(val))
        if "playbackActive" in item:
            bucket.setdefault("playbackActive", []).append(1.0 if item["playbackActive"] else 0.0)

    for path in glob.glob(os.path.join(root_dir, "**", "batterystats_*.txt"), recursive=True):
        m = re.match(r"batterystats_(.+)_iter\d+\.txt$", os.path.basename(path))
        if not m:
            continue
        scen = m.group(1)
        bucket = per_scenario_lists.setdefault(scen, {})
        for k, v in parse_batterystats_txt(path).items():
            bucket.setdefault(k, []).append(v)

    for path in glob.glob(os.path.join(root_dir, "**", "gfxinfo_*.txt"), recursive=True):
        m = re.match(r"gfxinfo_(.+)_iter\d+\.txt$", os.path.basename(path))
        if not m:
            continue
        scen = m.group(1)
        bucket = per_scenario_lists.setdefault(scen, {})
        for k, v in parse_gfxinfo_txt(path).items():
            bucket.setdefault(k, []).append(v)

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
        ("bs_cpu_total_ms", "UID CPU 总耗时 (batterystats, ms)", 1.0, " ms", True),
        ("bs_power_mah", "UID 估算耗电 (batterystats, mAh)", 1.0, " mAh", True),
        ("bs_wakelock_ms", "Partial Wakelock 时长 (ms)", 1.0, " ms", True),
        ("bs_audio_ms", "音频硬件激活时长 (ms)", 1.0, " ms", False),
        ("frameDurationCpuMs_p50", "帧耗时 P50 (ms)", 1.0, " ms", True),
        ("frameDurationCpuMs_p90", "帧耗时 P90 (ms)", 1.0, " ms", True),
        ("frameDurationCpuMs_p95", "帧耗时 P95 (ms)", 1.0, " ms", True),
        ("frameDurationCpuMs_p99", "帧耗时 P99 (ms)", 1.0, " ms", True),
        ("frameOverrunMs_p90", "帧超时 P90 (ms)", 1.0, " ms", True),
        ("gfx_janky_pct", "掉帧率 (gfxinfo, %)", 1.0, "%", True),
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
