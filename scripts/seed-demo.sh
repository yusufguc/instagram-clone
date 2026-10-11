#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

python3 seed_demo.py "$@"
