#!/usr/bin/env bash
# Live integration run WITHOUT Docker, for CI runners and disposable machines (Linux with Xvfb, Windows with Git Bash).
# It builds the plug-in and the test bundle from source, installs both into a COPY of DBeaver CE with DBeaver's own
# p2 director and runs the suite phases in a real workbench. Never use it on a machine whose DBeaver you work in:
# it starts DBeaver instances and, at the end of a phase, closes them.
#   DBEAVER_HOME=<unpacked DBeaver CE> tools/it/live.sh [phases...]     default: main restart closefolder closerestart disk console
# Output: build/live/out (it-<phase>.txt, screenshots, logs). Exit status 1 if a phase failed or timed out.
set -euo pipefail
cd "$(dirname "$0")/../.."
H=${DBEAVER_HOME:?set DBEAVER_HOME to an unpacked DBeaver CE}
PHASES=${*:-main restart closefolder closerestart disk console}
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) WIN=1; SEP=";"; GUI="$H/dbeaver.exe"; CON="$H/dbeaverc.exe"; p() { cygpath -m "$1"; } ;;
  *) WIN=0; SEP=":"; GUI="$H/dbeaver"; CON="$H/dbeaver"; p() { printf '%s' "$1"; } ;;
esac
PY=$(command -v python3 || command -v python)
W=$PWD/build/live; OUT=$W/out; WS=$W/ws; B=$W/b
rm -rf "$W"; mkdir -p "$OUT" "$B"/{bundle,src/plugins,src/features,feat,itc,itb,itsrc/plugins,itsrc/features,itfeat,p2,p2it} "$WS/General/.dbeaver" "$WS/General/Scripts"
log() { printf '==> %s\n' "$*" | tee -a "$OUT/live.log"; }

# ---- build (same steps as tools/package.sh, minus the container)
CPATH="$(p "$H/plugins")/*"
Q=$(date -u +%Y%m%d%H%M); VER=$(sed -n 's/^Bundle-Version: \(.*\)\.qualifier/\1/p' VerticalTabs/META-INF/MANIFEST.MF)
javac --release 21 -nowarn -proc:none -cp "$CPATH" -d "$B/bundle" $(find VerticalTabs/src -name '*.java')
cp -R VerticalTabs/icons VerticalTabs/schema VerticalTabs/plugin.xml "$B/bundle/"
sed "s/\.qualifier/.$Q/" VerticalTabs/META-INF/MANIFEST.MF > "$B/manifest.mf"
jar --create --file "$B/src/plugins/com.abapblog.verticaltabs_$VER.$Q.jar" --manifest "$B/manifest.mf" -C "$B/bundle" .
sed "s/\.qualifier/.$Q/" "VerticalTabs Feature/feature.xml" > "$B/feat/feature.xml"
jar --create --file "$B/src/features/com.abapblog.verticaltabs.feature_$VER.$Q.jar" -C "$B/feat" feature.xml
javac --release 21 -nowarn -proc:none -cp "$(p "$B/bundle")$SEP$CPATH" -d "$B/itc" $(find itest/src -name '*.java')
cp -R "$B/itc/." "$B/itb/"; cp itest/plugin.xml "$B/itb/"; sed "s/\.qualifier/.0/" itest/META-INF/MANIFEST.MF > "$B/itm.mf"
jar --create --file "$B/itsrc/plugins/com.abapblog.verticaltabs.it_1.0.0.0.jar" --manifest "$B/itm.mf" -C "$B/itb" .
printf '%s\n' '<?xml version="1.0" encoding="UTF-8"?>' '<feature id="com.abapblog.verticaltabs.it.feature" label="IT" version="1.0.0.0"><plugin id="com.abapblog.verticaltabs.it" version="0.0.0"/></feature>' > "$B/itfeat/feature.xml"
jar --create --file "$B/itsrc/features/com.abapblog.verticaltabs.it.feature_1.0.0.0.jar" -C "$B/itfeat" feature.xml

# ---- p2 repositories and install, with the DBeaver copy's own launcher
APP=$W/dbeaver; cp -R "$H" "$APP"
[[ $WIN == 1 ]] && { GUI="$APP/dbeaver.exe"; CON="$APP/dbeaverc.exe"; } || { GUI="$APP/dbeaver"; CON="$APP/dbeaver"; }
chmod +x "$GUI" "$CON" 2>/dev/null || true
eclipse() { "$CON" -nosplash -consoleLog -data "$(p "$W/ws-eclipse")" "$@" -vmargs -Declipse.p2.mirrors=false >>"$OUT/p2.log" 2>&1; }
pub() { eclipse -application org.eclipse.equinox.p2.publisher.FeaturesAndBundlesPublisher -compress -publishArtifacts -metadataRepository "file:$(p "$1")" -artifactRepository "file:$(p "$1")" -source "$(p "$2")"; }
pub "$B/p2" "$B/src"; pub "$B/p2it" "$B/itsrc"
eclipse -application org.eclipse.equinox.p2.director -repository "file:$(p "$B/p2"),file:$(p "$B/p2it")" \
  -installIU com.abapblog.verticaltabs.feature.feature.group,com.abapblog.verticaltabs.it.feature.feature.group
grep -h '^com.abapblog.verticaltabs' "$APP/configuration/org.eclipse.equinox.simpleconfigurator/bundles.info" | cut -d, -f1,2 | tee -a "$OUT/live.log"
printf '\n%s\n' -Duser.language=en -Duser.country=US -Dosgi.nl=en_US -Dproduct.config.disable=true >>"$APP/dbeaver.ini"
sed -i "s/^-Xmx.*/-Xmx${DBEAVER_XMX:-2g}/" "$APP/dbeaver.ini"

# ---- profile
settings=$WS/.metadata/.plugins/org.eclipse.core.runtime/.settings; mkdir -p "$WS/.metadata/.config" "$settings"
printf '%s\n' eclipse.preferences.version=1 sample.database.canceled=true ui.show.tip.of.the.day.on.startup=false \
  tipOfTheDayInitializer.notFirstRun=true ui.auto.update.check=false database.editor.connect.on.activate=false >"$settings/org.jkiss.dbeaver.core.prefs"
cp "$settings/org.jkiss.dbeaver.core.prefs" "$settings/org.jkiss.dbeaver.ui.app.standalone.prefs"
printf '%s\n' eclipse.preferences.version=1 REUSE_OPEN_EDITORS_BOOLEAN=false >"$settings/org.eclipse.ui.workbench.prefs"
"$PY" -I tools/it/seed.py "$WS/General"

if [[ $WIN == 0 ]]; then
  export DISPLAY=${DISPLAY:-:99} NO_AT_BRIDGE=1
  if ! xdpyinfo >/dev/null 2>&1; then
    Xvfb "$DISPLAY" -screen 0 1600x1000x24 -nolisten tcp >"$OUT/xvfb.log" 2>&1 &
    for _ in $(seq 50); do xdpyinfo >/dev/null 2>&1 && break; sleep 0.2; done
    openbox >"$OUT/openbox.log" 2>&1 &
  fi
fi
export WORKSPACETABS_ITEST=1 WORKSPACETABS_OUT=$(p "$OUT")
[[ $WIN == 1 ]] && export WORKSPACETABS_EXIT=1
start() {
  if [[ $phase == disk || $phase == console ]]; then unset WORKSPACETABS_NODISKSYNC; else export WORKSPACETABS_NODISKSYNC=1; fi
  "$GUI" -nosplash -data "$(p "$WS")" -f "$(p "$WS/General/Scripts/acceptance.sql")" >>"$OUT/dbeaver.log" 2>&1 &
  echo $! >"$W/pid"
}
stop() {
  if [[ $WIN == 1 ]]; then
    powershell -NoProfile -Command "Get-Process dbeaver -ErrorAction SilentlyContinue | ForEach-Object { \$_.CloseMainWindow() | Out-Null }" || true
    for _ in $(seq 20); do tasklist //FI "IMAGENAME eq dbeaver.exe" 2>/dev/null | grep -qi dbeaver.exe || return 0; sleep 1; done
    taskkill //F //IM dbeaver.exe >/dev/null 2>&1 || true
  else
    local w; w=$(xdotool search --name "^DBeaver " 2>/dev/null | head -1 || true)
    [[ -n "$w" ]] && xdotool windowactivate --sync "$w" key alt+F4 2>/dev/null || true
    for _ in $(seq 40); do pgrep -f -- "-Dosgi.requiredJavaVersion" >/dev/null || return 0; sleep 1
      local c; c=$(xdotool search --name "^Exit DBeaver" 2>/dev/null | head -1 || true)
      [[ -n "$c" ]] && xdotool windowactivate --sync "$c" key shift+Tab space 2>/dev/null || true
    done
    pkill -f -- "-Dosgi.requiredJavaVersion" || true
  fi
}
fail=0
for phase in $PHASES; do
  log "phase $phase"
  echo "$phase" >"$OUT/phase"; rm -f "$OUT/it-$phase.done"
  if [[ $phase == corrupt ]]; then
    S=$WS/.metadata/.plugins/com.abapblog.verticaltabs
    cp "$S/workspace-state.xml" "$S/workspace-state.xml.bak" 2>/dev/null || true
    printf '<workspace version="1"><folder id=' >"$S/workspace-state.xml"
  fi
  start
  limit=300; [[ $phase == bench ]] && limit=${BENCH_TIMEOUT:-1500}
  for _ in $(seq "$limit"); do [[ -f "$OUT/it-$phase.done" ]] && break; sleep 1; done
  [[ -f "$OUT/it-$phase.done" ]] || { log "phase $phase TIMED OUT"; fail=1; }
  stop
  cp "$WS/.metadata/.log" "$OUT/eclipse-$phase.log" 2>/dev/null || true
done
for f in "$OUT"/it-*.txt; do echo "---- $f"; cat "$f"; grep -q '^FAIL' "$f" && fail=1; done
exit $fail
