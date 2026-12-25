#!/usr/bin/env bash
# Runs INSIDE the disposable container (never on a host): fresh DBeaver CE, installs the Workspace Tabs update-site ZIP
# and the integration-test bundle with DBeaver's own p2 director, then runs the suite phases in a real workbench on Xvfb.
set -euo pipefail
APP=/home/qa/dbeaver DATA=/home/qa/.local/share/DBeaverData WS=$DATA/workspace6 OUT=/out
PHASES=${PHASES:-"main restart closefolder closerestart corrupt bench"}
STATE=$WS/.metadata/.plugins/com.abapblog.verticaltabs
mkdir -p "$OUT"
log() { printf '==> %s\n' "$*" | tee -a "$OUT/inside.log"; }
director() { "$APP/dbeaver" -nosplash -consoleLog -application org.eclipse.equinox.p2.director "$@" -data /tmp/director-ws -vmargs -Declipse.p2.mirrors=false >>"$OUT/director.log" 2>&1; }
tar xzf /in/dbeaver.tar.gz -C /home/qa
log "DBeaver: $(ls $APP/plugins | grep -m1 '^org.jkiss.dbeaver.core_')"
director -repository "jar:file:/in/product.zip!/,file:/in/p2it" -installIU com.abapblog.verticaltabs.feature.feature.group,com.abapblog.verticaltabs.it.feature.feature.group
grep -h '^com.abapblog.verticaltabs' "$APP/configuration/org.eclipse.equinox.simpleconfigurator/bundles.info" | cut -d, -f1,2 | tee -a "$OUT/inside.log"
if [[ -f /in/ghost.zip ]]; then
  director -repository "jar:file:/in/ghost.zip!/" -installIU dev.sqlghost.dbeaver.feature.feature.group
  log "SQL Ghost Text installed: $(grep -h '^dev.sqlghost' "$APP/configuration/org.eclipse.equinox.simpleconfigurator/bundles.info" | cut -d, -f1,2)"
fi
printf '%s\n' -Duser.language=en -Duser.country=US -Dosgi.nl=en_US -Dproduct.config.disable=true >>"$APP/dbeaver.ini"
sed -i "s/^-Xmx.*/-Xmx${DBEAVER_XMX:-3g}/" "$APP/dbeaver.ini"
settings=$WS/.metadata/.plugins/org.eclipse.core.runtime/.settings
mkdir -p "$WS/General/.dbeaver" "$WS/General/Scripts" "$WS/.metadata/.config" "$settings"
printf '%s\n' eclipse.preferences.version=1 sample.database.canceled=true ui.show.tip.of.the.day.on.startup=false \
  tipOfTheDayInitializer.notFirstRun=true ui.auto.update.check=false database.editor.connect.on.activate=false >"$settings/org.jkiss.dbeaver.core.prefs"
cp "$settings/org.jkiss.dbeaver.core.prefs" "$settings/org.jkiss.dbeaver.ui.app.standalone.prefs"
printf '%s\n' eclipse.preferences.version=1 REUSE_OPEN_EDITORS_BOOLEAN=false >"$settings/org.eclipse.ui.workbench.prefs"
# SQL Ghost Text (when installed): skip its application-modal first-run dialog, which would swallow posted
# key and mouse events; choose the Ghost provider as the dialog's default answer would.
printf '%s\n' eclipse.preferences.version=1 welcomeSeen=true providerPrompted=true completionProvider=ghost \
  >"$settings/dev.sqlghost.dbeaver.prefs"
python3 -I - "$WS/General" <<'PY'
import json, sys
p = sys.argv[1]
def c(name, typ, color=None):
    cfg = {"host": "db.invalid", "port": "5432", "database": "none", "url": "jdbc:postgresql://db.invalid:5432/none",
           "configurationType": "MANUAL", "type": typ, "auth-model": "native", "user": "nobody"}
    if color:
        cfg["color"] = color
    return {"provider": "postgresql", "driver": "postgres-jdbc", "name": name, "save-password": True, "configuration": cfg}
conn = {"it-pg": c("IT Postgres (unreachable)", "dev"), "it-dev": c("Local dev", "dev"), "it-test": c("Staging", "test"),
        "it-prod": c("Production", "prod"), "it-custom": c("Reporting (teal)", "dev", "0,150,136")}
json.dump({"folders": {}, "connections": conn}, open(f"{p}/.dbeaver/data-sources.json", "w"), indent=1)
bind = {"acceptance.sql": "it-pg", "second.sql": "it-pg", "col_dev.sql": "it-dev", "col_test.sql": "it-test",
        "col_prod.sql": "it-prod", "col_custom.sql": "it-custom"}
for n in list(bind) + ["col_none.sql"]:
    open(f"{p}/Scripts/{n}", "w").write("-- " + n + "\nselect 1;\n")
json.dump({"resources": {f"Scripts/{n}": {"default-datasource": d} for n, d in bind.items()}},
          open(f"{p}/.dbeaver/project-metadata.json", "w"), indent=1)
PY
export DISPLAY=:99 NO_AT_BRIDGE=1 WORKSPACETABS_ITEST=1 WORKSPACETABS_OUT=$OUT
Xvfb :99 -screen 0 1600x1000x24 -nolisten tcp >"$OUT/xvfb.log" 2>&1 &
for _ in $(seq 50); do xdpyinfo >/dev/null 2>&1 && break; sleep 0.2; done 2>/dev/null || sleep 2
openbox >"$OUT/openbox.log" 2>&1 &
start_dbeaver() { if [[ $phase == disk ]]; then unset WORKSPACETABS_NODISKSYNC; else export WORKSPACETABS_NODISKSYNC=1; fi
  setsid "$APP/dbeaver" -nosplash -f "$WS/General/Scripts/acceptance.sql" >>"$OUT/dbeaver.log" 2>&1 & echo $! >/tmp/dbeaver.pid; }
stop_dbeaver() {
  local w; w=$(xdotool search --name "^DBeaver " 2>/dev/null | head -1 || true)
  if [[ -n "$w" ]]; then
    xdotool windowactivate --sync "$w" key alt+F4 2>/dev/null || true
    for _ in $(seq 40); do pgrep -f -- "-Dosgi.requiredJavaVersion" >/dev/null || break; sleep 1
      c=$(xdotool search --name "^Exit DBeaver" 2>/dev/null | head -1 || true)
      [[ -n "$c" ]] && xdotool windowactivate --sync "$c" key shift+Tab space 2>/dev/null || true
    done
  fi
  pkill -f -- "-Dosgi.requiredJavaVersion" || true
  for _ in $(seq 30); do pgrep -f -- "-Dosgi.requiredJavaVersion" >/dev/null || break; sleep 1; done
}
for phase in $PHASES; do
  log "phase $phase"
  echo "$phase" >"$OUT/phase"
  rm -f "$OUT/it-$phase.done"
  if [[ $phase == corrupt ]]; then
    cp "$STATE/workspace-state.xml" "$STATE/workspace-state.xml.bak" 2>/dev/null || true
    printf '<workspace version="1"><folder id=' >"$STATE/workspace-state.xml"
  fi
  start_dbeaver
  limit=300; [[ $phase == bench ]] && limit=${BENCH_TIMEOUT:-1500}
  for _ in $(seq "$limit"); do [[ -f "$OUT/it-$phase.done" ]] && break; sleep 1; done
  [[ -f "$OUT/it-$phase.done" ]] || log "phase $phase TIMED OUT"
  scrot "$OUT/shot-$phase.png" 2>/dev/null || true
  stop_dbeaver
  cp "$WS/.metadata/.log" "$OUT/eclipse-$phase.log" 2>/dev/null || true
done
cp "$STATE"/workspace-state.xml* "$OUT/" 2>/dev/null || true
log "all phases finished"
