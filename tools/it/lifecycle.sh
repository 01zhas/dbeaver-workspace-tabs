#!/usr/bin/env bash
# Resource-operation probe in a disposable real DBeaver, with Workspace Tabs or without it (the baseline).
#   tools/it/lifecycle.sh "<sizes>" [plugin.zip]      e.g.  tools/it/lifecycle.sh "10 100" build/x.zip
# Output: build/lifecycle-out/<label>/ (probe.txt, threads-*.txt, eclipse.log). GHOST_ZIP adds SQL Ghost Text.
set -euo pipefail
cd "$(dirname "$0")/../.."
export JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk@21} PATH="/opt/homebrew/opt/openjdk@21/bin:$PATH"
QA=${QA_TOOLS:-$HOME/Projects/dbeaver-sql-autocomplete/build}
TGZ=${DBEAVER_TGZ:-$QA/qa-tools/dbeaver-ce-26.2.4-linux-aarch64.tar.gz}
JDK=${QA_LINUX_JDK:-$QA/qa-linux-jdk21}
IMAGE=${QA_IMAGE:-sqlghost-isolated:1}
PLUGINS=${DBEAVER_PLUGIN_DIR:-/Applications/DBeaver.app/Contents/Eclipse/plugins}
SIZES=$1; ZIP=${2:-}; LABEL=${LABEL:-$([[ -n $ZIP ]] && echo tabs || echo baseline)}
if [[ ! -d build/p2life ]] || [[ -n $(find itest-lifecycle -newer build/p2life -type f) ]]; then
  W=$(mktemp -d "$PWD/build/life.XXXXXX"); mkdir -p "$W/classes" "$W/src/plugins" "$W/src/features" "$W/feat" "$W/repo"
  javac --release 21 -nowarn -proc:none -cp "$PLUGINS/*" -d "$W/classes" $(find itest-lifecycle/src -name '*.java')
  cp itest-lifecycle/plugin.xml "$W/classes/"; sed "s/\.qualifier/.0/" itest-lifecycle/META-INF/MANIFEST.MF > "$W/manifest.mf"
  jar --create --file "$W/src/plugins/lifecycle.probe_1.0.0.0.jar" --manifest "$W/manifest.mf" -C "$W/classes" .
  printf '%s\n' '<?xml version="1.0" encoding="UTF-8"?>' '<feature id="lifecycle.probe.feature" label="Lifecycle probe" version="1.0.0.0"><plugin id="lifecycle.probe" version="0.0.0"/></feature>' > "$W/feat/feature.xml"
  jar --create --file "$W/src/features/lifecycle.probe.feature_1.0.0.0.jar" -C "$W/feat" feature.xml
  docker run --rm --label dev.workspacetabs.test=1 -v "$TGZ:/in/dbeaver.tar.gz:ro" -v "$JDK:/jdk:ro" -v "$W:/work" "$IMAGE" bash -c '
    set -e; mkdir -p /tmp/app && tar xzf /in/dbeaver.tar.gz -C /tmp/app
    /tmp/app/dbeaver/dbeaver -nosplash -data /tmp/ws -application org.eclipse.equinox.p2.publisher.FeaturesAndBundlesPublisher -metadataRepository file:/work/repo -artifactRepository file:/work/repo -source /work/src -compress -publishArtifacts -vmargs -Declipse.p2.mirrors=false' >/dev/null
  [[ -d build/p2life ]] && mv build/p2life "$W/previous"
  mv "$W/repo" build/p2life
fi
OUT=$(mkdir -p build/lifecycle-out && mktemp -d "$PWD/build/lifecycle-out/$LABEL.XXXXXX")
chmod 755 "$OUT"; echo "$SIZES" > "$OUT/sizes"
EXTRA=()
if [[ -n $ZIP ]]; then case $ZIP in /*) ;; *) ZIP=$PWD/$ZIP ;; esac; EXTRA+=(-v "$ZIP:/in/product.zip:ro"); fi
if [[ -n ${GHOST_ZIP:-} ]]; then EXTRA+=(-v "$GHOST_ZIP:/in/ghost.zip:ro"); fi
docker run --rm --label dev.workspacetabs.test=1 --shm-size=1g --network none -e LIMIT="${LIMIT:-600}" ${EXTRA[@]+"${EXTRA[@]}"} \
  -v "$TGZ:/in/dbeaver.tar.gz:ro" -v "$PWD/build/p2life:/in/p2life:ro" -v "$PWD/tools/it:/it:ro" -v "$OUT:/out" "$IMAGE" bash /it/lifecycle-inside.sh
echo "$OUT"; cat "$OUT/probe.txt" 2>/dev/null || cat "$OUT/inside.log"
