#!/usr/bin/env python3
import json
import sys

def main():
    models = json.loads(sys.stdin.read())
    req_model = sys.argv[1].strip() if len(sys.argv) > 1 else "auto"
    req_ver = sys.argv[2].strip() if len(sys.argv) > 2 else "auto"

    preferred = [
        "tokay", "caiman", "komodo",
        "shiba", "husky", "akita",
        "panther", "cheetah", "lynx",
        "oriole", "raven", "bluejay",
    ]
    phys = [m for m in models if m.get("form") == "PHYSICAL" and m.get("supportedVersionIds")]
    chosen = None
    if req_model and req_model != "auto":
        for m in phys:
            if m.get("id") == req_model:
                chosen = m
                break
    if chosen is None:
        by_id = {m.get("id"): m for m in phys}
        for pid in preferred:
            if pid in by_id:
                chosen = by_id[pid]
                break
    if chosen is None:
        for m in phys:
            if "pixel" in (m.get("name") or "").lower():
                chosen = m
                break
    if chosen is None and phys:
        chosen = phys[0]
    if chosen is None:
        sys.exit("No physical Android devices available in Firebase Test Lab")

    vers = sorted(chosen["supportedVersionIds"], key=lambda v: int(v) if v.isdigit() else 0)
    ver = req_ver if (req_ver and req_ver != "auto" and req_ver in vers) else vers[-1]
    print(f"{chosen['id']} {ver} {chosen.get('name', '')}")

if __name__ == "__main__":
    main()
