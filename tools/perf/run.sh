#!/usr/bin/env bash
# UI pause measurement in a real DBeaver workbench: pane resize, editor tab switching, editor scroll.
# Works on a COPY of DBeaver CE, optionally with the published Platypus bundles added. Linux (Xvfb) and Windows (Git Bash).
#   DBEAVER_HOME=<unpacked DBeaver CE> [PLATYPUS_ZIP=<platypus portable zip>] tools/perf/run.sh <label>
# Output: build/perf/out/perf-<label>.txt
set -euo pipefail
cd "$(dirname "$0")/../.."
H=${DBEAVER_HOME:?set DBEAVER_HOME}; LABEL=${1:-run}
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) WIN=1; p() { cygpath -m "$1"; }; GUI=dbeaver.exe ;;
  *) WIN=0; p() { printf '%s' "$1"; }; GUI=dbeaver ;;
esac
PY=$(command -v python3 || command -v python)
W=$PWD/build/perf; OUT=$W/out; WS=$W/ws; APP=$W/app
mkdir -p "$PWD/perf-results"; rm -rf "$W"; mkdir -p "$OUT" "$W/c" "$WS/General/Scripts" "$WS/General/.dbeaver"
cp -R "$H" "$APP"
BI="$APP/configuration/org.eclipse.equinox.simpleconfigurator/bundles.info"

# optional: published Platypus bundles on top (same jars a Platypus user gets)
if [[ -n "${PLATYPUS_ZIP:-}" ]]; then
  mkdir -p "$W/plat"; (cd "$W/plat" && jar xf "$(p "$PLATYPUS_ZIP")")
  "$PY" -I - "$W/plat/plugins" "$APP/plugins" "$BI" <<'PY'
import sys, os, re, zipfile, shutil
src, dst, bi = sys.argv[1:4]
lines = []
for j in sorted(os.listdir(src)):
    if not j.endswith('.jar') or os.path.exists(os.path.join(dst, j)): continue
    m = zipfile.ZipFile(os.path.join(src, j)).read('META-INF/MANIFEST.MF').decode().replace('\r\n ', '').replace('\n ', '')
    sn = re.search(r'Bundle-SymbolicName: ([^;\r\n]+)', m).group(1).strip(); v = re.search(r'Bundle-Version: (\S+)', m).group(1)
    shutil.copy(os.path.join(src, j), dst)
    start = 'true' if sn.startswith(('dev.', 'com.abapblog')) else 'false'
    lines.append(f"{sn},{v},plugins/{j},4,{start}")
open(bi, 'a').write('\n' + '\n'.join(lines) + '\n')
print('Platypus bundles added:', len(lines))
PY
fi

# the measuring bundle
javac --release 21 -nowarn -proc:none -cp "$(p "$APP/plugins")/*" -d "$W/c" $(find tools/perf/bundle/src -name '*.java')
cp tools/perf/bundle/plugin.xml "$W/c/"; sed "s/\.qualifier/.0/" tools/perf/bundle/META-INF/MANIFEST.MF > "$W/m.mf"
jar --create --file "$APP/plugins/perf.uipause_1.0.0.0.jar" --manifest "$W/m.mf" -C "$W/c" .
printf '\nperf.uipause,1.0.0.0,plugins/perf.uipause_1.0.0.0.jar,4,true\n' >> "$BI"

# workspace: one project with a 20,000-line script and 8 small ones
"$PY" -I - "$WS/General/Scripts" <<'PY'
import sys, random
d = sys.argv[1]; random.seed(2)
open(f"{d}/big.sql", "w").write("\n".join(f"select c{i%15+1}, n1, d1 from t where id = {i} and n2 > {random.randint(0,1000)} -- line {i}" for i in range(20000)) + "\n")
for i in range(1, 9):
    open(f"{d}/tab_{i}.sql", "w").write("\n".join(f"select {j} as c{j}, now() from t where id = {j*i}" for j in range(300)) + "\n")
PY
settings=$WS/.metadata/.plugins/org.eclipse.core.runtime/.settings; mkdir -p "$settings"
printf '%s\n' eclipse.preferences.version=1 sample.database.canceled=true ui.show.tip.of.the.day.on.startup=false \
  tipOfTheDayInitializer.notFirstRun=true ui.auto.update.check=false >"$settings/org.jkiss.dbeaver.core.prefs"
cp "$settings/org.jkiss.dbeaver.core.prefs" "$settings/org.jkiss.dbeaver.ui.app.standalone.prefs"
printf '\n%s\n' -Duser.language=en -Duser.country=US -Dosgi.nl=en_US -Dproduct.config.disable=true -Dperf.settle=45000 >>"$APP/dbeaver.ini"
sed -i "s/^-Xmx.*/-Xmx1g/" "$APP/dbeaver.ini"

if [[ $WIN == 0 ]]; then
  export DISPLAY=${DISPLAY:-:99} NO_AT_BRIDGE=1
  if ! xdpyinfo >/dev/null 2>&1; then
    Xvfb "$DISPLAY" -screen 0 1600x1000x24 -nolisten tcp >"$OUT/xvfb.log" 2>&1 &
    for _ in $(seq 50); do xdpyinfo >/dev/null 2>&1 && break; sleep 0.2; done
    openbox >"$OUT/openbox.log" 2>&1 &
  fi
fi
export PERF_OUT=$(p "$OUT") PERF_EXIT=1
"$APP/$GUI" -nosplash -nl en -data "$(p "$WS")" -f "$(p "$WS/General/Scripts/big.sql")" >"$OUT/dbeaver.log" 2>&1 &
for _ in $(seq 240); do [[ -f "$OUT/perf.done" ]] && break; sleep 1; done
# make sure this DBeaver copy is gone before the next run reuses the folder
sleep 3
if [[ $WIN == 1 ]]; then taskkill //F //IM dbeaver.exe >/dev/null 2>&1 || true; sleep 3; else pkill -f -- "-Dosgi.requiredJavaVersion" || true; sleep 2; fi
if [[ -f "$OUT/perf-result.txt" ]]; then { echo "== $LABEL"; cat "$OUT/perf-result.txt"; } | tee "$OUT/perf-$LABEL.txt" "$PWD/perf-results/perf-$LABEL.txt" >/dev/null; cat "$PWD/perf-results/perf-$LABEL.txt"; else echo "no result for $LABEL"; tail -30 "$OUT/dbeaver.log"; exit 1; fi
