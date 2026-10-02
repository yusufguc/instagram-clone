#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../tools/seeder"

go run . "$@"
