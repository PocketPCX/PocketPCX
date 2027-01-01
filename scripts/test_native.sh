#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cmake -S "$ROOT/native" -B /tmp/ppcx_host_build -G Ninja >/dev/null
cmake --build /tmp/ppcx_host_build
/tmp/ppcx_host_build/pocketpcx_core_tests
