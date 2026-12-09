#!/usr/bin/env python3
"""Shows the version the launcher will carry, and moves the alpha baseline.

Local doc: docs/versioning.md.

Files this tool owns:
- VERSION           the release line, e.g. 0.1.0
- VERSION-BASELINE  the CI run number at which the CURRENT line started

The rule has no hand-edited counter:
- alpha (every CI build): versionName is x.y.z-alpha.<run - baseline> and versionCode is
  10000 + <run>. The counter restarts at 1 whenever VERSION moves to a new line, and
  --new-line records the run that line started from.
- pull request: x.y.z-pr<number> with versionCode 1, so a preview can never outrank a
  main build on a phone (the workflow does this; nothing to bump here).
- local build (no CI environment): x.y.z-alpha.local with versionCode 1. It must not
  claim a CI number it does not have.

Usage:
  python3 tools/bump_version.py                        # shape of the next alpha build
  python3 tools/bump_version.py --show                  # same, and it never writes anything
  python3 tools/bump_version.py --run 483               # resolve that run number to a name
  python3 tools/bump_version.py --new-line              # VERSION changed: baseline = newest run
  python3 tools/bump_version.py --new-line --run 483    # explicit baseline
"""
import argparse
import json
import os
import pathlib
import sys
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
VERSION = ROOT / "VERSION"
BASELINE = ROOT / "VERSION-BASELINE"
REPO = "AdoreXue/Strata-Launcher"
CODE_OFFSET = 10000


def read_text(path: pathlib.Path) -> str:
    return path.read_text(encoding="utf-8").strip()


def parse_int(raw: str, where: str) -> int:
    try:
        value = int(raw)
    except ValueError:
        sys.exit(f"{where} must be a number, got {raw!r}")
    if value < 0:
        sys.exit(f"{where} must not be negative, got {value}")
    return value


def latest_run_number(token: str) -> int:
    """Newest CI run on main, which is what a new line starts at."""
    url = (f"https://api.github.com/repos/{REPO}/actions/runs"
           "?branch=main&per_page=1&exclude_pull_requests=true")
    req = urllib.request.Request(url)
    req.add_header("Accept", "application/vnd.github+json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(req, timeout=30) as resp:
        payload = json.loads(resp.read().decode("utf-8-sig"))
    runs = payload.get("workflow_runs") or []
    if not runs:
        sys.exit("no workflow runs found; pass --run <number> instead")
    return int(runs[0]["run_number"])


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--show", action="store_true",
                        help="print the rule's result (never writes anything)")
    parser.add_argument("--new-line", action="store_true",
                        help="VERSION just changed: set VERSION-BASELINE so alpha restarts at 1")
    parser.add_argument("--run", type=int,
                        help="a CI run number: the baseline for --new-line, the build for --show")
    args = parser.parse_args()

    if not VERSION.exists():
        sys.exit(f"missing {VERSION}")
    base = read_text(VERSION)
    if base.count(".") != 2 or not all(part.isdigit() for part in base.split(".")):
        sys.exit(f"VERSION must be x.y.z, got {base!r}")

    if args.new_line:
        if args.show:
            sys.exit("--new-line writes VERSION-BASELINE; drop --show")
        token = os.environ.get("GITHUB_TOKEN") or os.environ.get("PAT") or ""
        run = args.run if args.run is not None else latest_run_number(token)
        if run < 0:
            sys.exit(f"--run must not be negative, got {run}")
        if BASELINE.exists():
            current = parse_int(read_text(BASELINE) or "0", "VERSION-BASELINE")
            if run < current:
                # A baseline that moves backwards would hand today's build a smaller alpha
                # counter than yesterday's, so refuse instead of publishing a version that
                # looks older than the one already installed.
                sys.exit(f"run {run} is behind VERSION-BASELINE={current}; "
                         "pass a newer --run, or --new-line without --run")
        BASELINE.write_text(f"{run}\n", encoding="utf-8")
        print(f"baseline={run} (run at which {base} starts)")
        print(f"next alpha build of {base} is {base}-alpha.1 (code {CODE_OFFSET + run + 1})")
        print("commit VERSION and VERSION-BASELINE together")
        return 0

    baseline = parse_int(read_text(BASELINE), "VERSION-BASELINE") if BASELINE.exists() else 0

    # The alpha line bumps no file: the CI run number itself is the counter.
    if args.run is not None:
        counter = args.run - baseline
        if counter < 1:
            sys.exit(f"run {args.run} with VERSION-BASELINE={baseline} is not an alpha build "
                     "of this line; run --new-line after changing VERSION")
        print(f"{base}-alpha.{counter}")
        print(f"code={CODE_OFFSET + args.run} baseline={baseline} run={args.run}")
        return 0

    print(f"{base}-alpha.<run - {baseline}>")
    print(f"code=<{CODE_OFFSET} + run> baseline={baseline}")
    print("alpha bumps nothing: the CI run number is the counter")
    print(f"local build (no CI environment): {base}-alpha.local, code 1")
    print("move the baseline with --new-line only when VERSION goes to a new line")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
