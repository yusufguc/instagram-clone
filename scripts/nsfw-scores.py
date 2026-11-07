#!/usr/bin/env python3
"""Scores every image in a folder with the local model service and prints numbers only.

    python3 scripts/nsfw-scores.py <folder> [--no-names] [--url URL]

One `file,score` row per image on stdout, then a summary on stderr: how many images score at or above each
threshold. The images are only sent to the model service (by default on this machine, localhost:8001) and are
never printed, copied or stored. With --no-names the files are numbered instead of named, so the output can be
shared without revealing what the files are called.

Meant for choosing the moderation thresholds (moderation.nsfw.flagged-threshold / rejected-threshold): run it on a
folder of ordinary photos to see how many would be flagged by mistake, and on a folder of the content the
thresholds are meant to catch to see how many would be caught.
"""
import argparse
import json
import sys
import urllib.error
import urllib.request
import uuid
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp"}
THRESHOLDS = (0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9)


def score(path: Path, url: str):
    boundary = uuid.uuid4().hex
    head = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"image\"; filename=\"image\"\r\n"
            "Content-Type: application/octet-stream\r\n\r\n").encode()
    body = head + path.read_bytes() + f"\r\n--{boundary}--\r\n".encode()
    request = urllib.request.Request(url, data=body, headers={"Content-Type": f"multipart/form-data; boundary={boundary}"})
    try:
        with urllib.request.urlopen(request, timeout=60) as response:
            return json.load(response)["unsafe_score"]
    except urllib.error.URLError as e:
        if isinstance(getattr(e, "reason", None), ConnectionRefusedError):
            raise SystemExit(f"cannot reach the model service at {url} (is it running? docker compose up -d nsfw-model)")
        return None
    except Exception:
        return None


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("folder", type=Path)
    parser.add_argument("--url", default="http://localhost:8001/classify")
    parser.add_argument("--no-names", action="store_true", help="number the files instead of naming them")
    args = parser.parse_args()

    if not args.folder.is_dir():
        print(f"not a folder: {args.folder}", file=sys.stderr)
        return 2
    files = sorted(p for p in args.folder.rglob("*") if p.is_file() and p.suffix.lower() in EXTENSIONS)
    if not files:
        print(f"no images ({', '.join(sorted(EXTENSIONS))}) in {args.folder}", file=sys.stderr)
        return 2

    with ThreadPoolExecutor(max_workers=4) as pool:
        scores = list(pool.map(lambda p: score(p, args.url), files))

    print("file,score")
    for i, (path, s) in enumerate(zip(files, scores), start=1):
        name = f"#{i}" if args.no_names else str(path.relative_to(args.folder)).replace(",", "_")
        print(f"{name},{'' if s is None else f'{s:.3f}'}")

    scored = [s for s in scores if s is not None]
    print(f"\n{len(scored)} of {len(files)} images scored" + (f", {len(files) - len(scored)} failed" if len(scored) < len(files) else ""),
          file=sys.stderr)
    print("threshold  at or above", file=sys.stderr)
    for t in THRESHOLDS:
        n = sum(1 for s in scored if s >= t)
        print(f"  {t:.2f}     {n:4d}  ({100 * n / len(scored):.1f}%)" if scored else f"  {t:.2f}", file=sys.stderr)
    return 0 if scored else 1


if __name__ == "__main__":
    sys.exit(main())
