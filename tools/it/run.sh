#!/usr/bin/env bash
# Real-DBeaver integration run in a disposable Linux/Xvfb container (never the host's DBeaver).
#   tools/it/run.sh [phases...]        default: main restart corrupt bench
# Output: build/it-out/ (it-<phase>.txt results, screenshots, logs). Exit status 1 if any phase failed or timed out.
set -euo pipefail
cd "$(dirname "$0")/../.."
QA=${QA_TOOLS:-$HOME/Projects/dbeaver-sql-autocomplete/build}
TGZ=${DBEAVER_TGZ:-$QA/qa-tools/dbeaver-ce-26.2.4-linux-aarch64.tar.gz}
IMAGE=${QA_IMAGE:-sqlghost-isolated:1}
[[ $# -gt 0 ]] && export PHASES="$*"
ZIP=${PLUGIN_ZIP:-$(ls build/workspace-tabs-update-site-*.zip | sort | tail -1)}
OUT=$PWD/build/it-out; rm -rf "$OUT"; mkdir -p "$OUT"
NAME=workspacetabs-it-$$
extra=()
[[ -n "${GHOST_ZIP:-}" ]] && extra+=(-v "$GHOST_ZIP:/in/ghost.zip:ro")
docker run --name "$NAME" --label dev.workspacetabs.test=1 --shm-size=1g --network none \
  -e PHASES -e DBEAVER_XMX -e BENCH_TIMEOUT -e WORKSPACETABS_BENCH_SIZES \
  -v "$TGZ:/in/dbeaver.tar.gz:ro" -v "$PWD/$ZIP:/in/product.zip:ro" -v "$PWD/build/p2it:/in/p2it:ro" \
  -v "$PWD/tools/it:/it:ro" -v "$OUT:/out" "${extra[@]}" "$IMAGE" bash /it/inside.sh
docker rm -f "$NAME" >/dev/null 2>&1 || true
fail=0
for f in "$OUT"/it-*.txt; do echo "---- $f"; cat "$f"; grep -q '^FAIL' "$f" && fail=1; done
grep -q "TIMED OUT" "$OUT/inside.log" && fail=1
exit $fail
