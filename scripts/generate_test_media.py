#!/usr/bin/env python3
"""Generate deterministic synthetic test audio (WAV), enhanced word-by-word LRC, and cover PNG."""
import math
import os
import struct
import sys
import wave
import zlib


def generate_wav(path: str, duration_sec: int = 45, sample_rate: int = 22050) -> None:
    """Generate a pleasant 45s harmonic chord arpeggio WAV (mono 16-bit, ~1.98 MB)."""
    num_samples = duration_sec * sample_rate
    # Cmaj7 -> Am7 -> Fmaj7 -> G7 chord frequencies (Hz)
    chords = [
        (261.63, 329.63, 392.00, 493.88),
        (220.00, 261.63, 329.63, 392.00),
        (174.61, 220.00, 261.63, 329.63),
        (196.00, 246.94, 293.66, 349.23),
    ]
    frames = bytearray(num_samples * 2)
    two_pi = 2.0 * math.pi
    for i in range(num_samples):
        t = i / sample_rate
        chord = chords[int(t // 4) % len(chords)]
        # Gentle envelope + 4-note chord so audio DSP & LoudnessEnhancer stay actively loaded
        env = 0.65 + 0.35 * math.sin(two_pi * 0.5 * t)
        val = sum(math.sin(two_pi * f * t) for f in chord) / len(chord)
        sample = int(max(-32767, min(32767, val * env * 18000)))
        struct.pack_into("<h", frames, i * 2, sample)

    with wave.open(path, "wb") as wf:
        wf.setnchannels(1)
        wf.setsampwidth(2)
        wf.setframerate(sample_rate)
        wf.writeframes(frames)


def generate_lrc(path: str, duration_sec: int = 45) -> None:
    """Generate enhanced word-by-word LRC so lyric scroll & karaoke highlight stay active."""
    lines = [
        "[ti:Ame Benchmark Track]",
        "[ar:Ame Test Suite]",
        "[al:Power Benchmark]",
    ]
    phrases = [
        ("Ame", "Player", "real", "time", "lyric", "benchmark"),
        ("Testing", "blur", "cover", "and", "frame", "timing"),
        ("Measuring", "CPU", "user", "kernel", "power", "usage"),
        ("Audio", "pipeline", "loudness", "DSP", "active", "now"),
        ("Smooth", "scrolling", "word", "by", "word", "highlight"),
    ]
    sec = 0.0
    idx = 0
    while sec < duration_sec - 1.5:
        words = phrases[idx % len(phrases)]
        m = int(sec // 60)
        s = sec % 60
        parts = [f"[{m:02d}:{s:05.2f}]"]
        for w_idx, word in enumerate(words):
            wt = sec + w_idx * 0.30
            wm = int(wt // 60)
            ws = wt % 60
            parts.append(f"<{wm:02d}:{ws:05.2f}>{word} ")
        lines.append("".join(parts).strip())
        sec += 2.0
        idx += 1

    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines) + "\n")


def generate_png(path: str, width: int = 512, height: int = 512) -> None:
    """Generate a colorful 512x512 gradient PNG cover without external dependencies."""
    raw = bytearray()
    for y in range(height):
        raw.append(0)  # filter type None
        yf = y / max(1, height - 1)
        for x in range(width):
            xf = x / max(1, width - 1)
            r = int(40 + 195 * xf)
            g = int(50 + 160 * (1.0 - yf))
            b = int(120 + 120 * (0.5 * xf + 0.5 * yf))
            raw.extend((r, g, b))

    def chunk(tag: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(bytes(raw), 6)) + chunk(b"IEND", b"")
    with open(path, "wb") as f:
        f.write(png)


def main() -> None:
    out_dir = sys.argv[1] if len(sys.argv) > 1 else "test_media"
    os.makedirs(out_dir, exist_ok=True)
    generate_wav(os.path.join(out_dir, "bench_track.wav"))
    generate_lrc(os.path.join(out_dir, "bench_track.lrc"))
    generate_png(os.path.join(out_dir, "bench_track.png"))
    for name in ("bench_track.wav", "bench_track.lrc", "bench_track.png"):
        p = os.path.join(out_dir, name)
        print(f"Generated {p} ({os.path.getsize(p)} bytes)")


if __name__ == "__main__":
    main()
