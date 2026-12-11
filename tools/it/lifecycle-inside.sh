#!/usr/bin/env bash
# Runs INSIDE the disposable container.
set -euo pipefail
APP=/home/qa/dbeaver DATA=/home/qa/.local/share/DBeaverData WS=$DATA/workspace6 OUT=/out
director() { "$APP/dbeaver" -nosplash -consoleLog -application org.eclipse.equinox.p2.director "$@" -data /tmp/director-ws -vmargs -Declipse.p2.mirrors=false >>"$OUT/director.log" 2>&1; }
tar xzf /in/dbeaver.tar.gz -C /home/qa
director -repository file:/in/p2life -installIU lifecycle.probe.feature.feature.group
if [[ -f /in/product.zip ]]; then director -repository "jar:file:/in/product.zip!/" -installIU com.abapblog.verticaltabs.feature.feature.group; fi
if [[ -f /in/ghost.zip ]]; then director -repository "jar:file:/in/ghost.zip!/" -installIU dev.sqlghost.dbeaver.feature.feature.group; fi
grep -hE '^(com.abapblog|dev.sqlghost|lifecycle)' "$APP/configuration/org.eclipse.equinox.simpleconfigurator/bundles.info" | cut -d, -f1,2 | tee -a "$OUT/inside.log"
printf '%s\n' -Duser.language=en -Duser.country=US -Dosgi.nl=en_US -Dproduct.config.disable=true >>"$APP/dbeaver.ini"
sed -i "s/^-Xmx.*/-Xmx3g/" "$APP/dbeaver.ini"
settings=$WS/.metadata/.plugins/org.eclipse.core.runtime/.settings
mkdir -p "$WS/General/.dbeaver" "$WS/General/Scripts" "$settings"
printf '%s\n' eclipse.preferences.version=1 sample.database.canceled=true ui.show.tip.of.the.day.on.startup=false \
  tipOfTheDayInitializer.notFirstRun=true ui.auto.update.check=false >"$settings/org.jkiss.dbeaver.core.prefs"
cp "$settings/org.jkiss.dbeaver.core.prefs" "$settings/org.jkiss.dbeaver.ui.app.standalone.prefs"
printf '%s\n' eclipse.preferences.version=1 REUSE_OPEN_EDITORS_BOOLEAN=false >"$settings/org.eclipse.ui.workbench.prefs"
# SQL Ghost Text (when installed): skip its application-modal first-run dialog, which would swallow posted
# key and mouse events; choose the Ghost provider as the dialog's default answer would.
printf '%s\n' eclipse.preferences.version=1 welcomeSeen=true providerPrompted=true completionProvider=ghost \
  >"$settings/dev.sqlghost.dbeaver.prefs"
if grep -q '^flow' "$OUT/sizes"; then # nested folders, every script bound to a (never reachable) connection
  echo database.editor.connect.on.activate=false >>"$settings/org.jkiss.dbeaver.core.prefs"
  python3 -I - "$WS/General" <<'PY'
import json, os, sys
p = sys.argv[1]
cfg = {"host": "db.invalid", "port": "5432", "database": "none", "url": "jdbc:postgresql://db.invalid:5432/none",
       "configurationType": "MANUAL", "type": "dev", "auth-model": "native", "user": "nobody"}
json.dump({"folders": {}, "connections": {"it-pg": {"provider": "postgresql", "driver": "postgres-jdbc",
           "name": "Unreachable", "save-password": True, "configuration": cfg}}}, open(f"{p}/.dbeaver/data-sources.json", "w"))
files = ["src/s0", "src/s1", "src/s2", "src/sub/n0", "src/sub/n1", "move/m0", "move/m1", "del/d0", "del/d1"]
for f in files:
    os.makedirs(os.path.dirname(f"{p}/Scripts/ui/{f}"), exist_ok=True)
    open(f"{p}/Scripts/ui/{f}.sql", "w").write(f"-- {f}\nselect 1;\n")
json.dump({"resources": {f"Scripts/ui/{f}.sql": {"default-datasource": "it-pg"} for f in files}},
          open(f"{p}/.dbeaver/project-metadata.json", "w"))
PY
fi
export DISPLAY=:99 NO_AT_BRIDGE=1 LIFECYCLE_OUT=$OUT
Xvfb :99 -screen 0 1600x1000x24 -nolisten tcp >"$OUT/xvfb.log" 2>&1 &
for _ in $(seq 50); do xdpyinfo >/dev/null 2>&1 && break; sleep 0.2; done 2>/dev/null || sleep 2
openbox >"$OUT/openbox.log" 2>&1 &
setsid "$APP/dbeaver" -nosplash >"$OUT/dbeaver.log" 2>&1 &
if grep -q '^flow' "$OUT/sizes"; then
  for _ in $(seq "$LIMIT"); do [[ -f $OUT/second-launch ]] && break; sleep 1; done
  for _ in $(seq 90); do
    pgrep -f -- "-Dosgi.requiredJavaVersion" >/dev/null || break; sleep 1
    c=$(xdotool search --name "^Exit DBeaver" 2>/dev/null | head -1 || true)
    [[ -n $c ]] && xdotool windowactivate --sync "$c" key shift+Tab space 2>/dev/null || true
  done
  sleep 3
  setsid "$APP/dbeaver" -nosplash >"$OUT/dbeaver2.log" 2>&1 &
fi
for _ in $(seq "$LIMIT"); do grep -q '^# DONE' "$OUT/probe.txt" 2>/dev/null && break; sleep 1; done
grep -q '^# DONE' "$OUT/probe.txt" 2>/dev/null || echo "TIMED OUT" | tee -a "$OUT/probe.txt"
scrot -o "$OUT/screen.png" 2>/dev/null || true
cp "$WS/General/.dbeaver/project-metadata.json" "$OUT/" 2>/dev/null || true
cp "$WS/.metadata/.plugins/com.abapblog.verticaltabs/diagnostics.log" "$OUT/" 2>/dev/null || true
cp "$WS/.metadata/.log" "$OUT/eclipse.log" 2>/dev/null || true
