#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="/tmp/ppcx_jvm_out"
mkdir -p "$OUT"
javac -d "$OUT" "$ROOT/tests/unit/HostUnitTests.java"
cd "$ROOT"
java -cp "$OUT" HostUnitTests
