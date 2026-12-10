#!/usr/bin/env bash
# Build the installable p2 update site (and a ZIP archive of it).
#   tools/package.sh [version]     version defaults to the one in META-INF/MANIFEST.MF (qualifier = UTC timestamp)
# The p2 publisher runs inside a disposable Linux container with the DBeaver CE tarball mounted read-only
# (never the host's DBeaver). Requires Docker and the DBeaver Linux tarball + JDK 21 used by the SQL Ghost test rig.
set -euo pipefail
cd "$(dirname "$0")/.."
export JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk@21} PATH="${JAVA_HOME}/bin:$PATH"
QA=${QA_TOOLS:-$HOME/Projects/dbeaver-sql-autocomplete/build}
TGZ=${DBEAVER_TGZ:-$QA/qa-tools/dbeaver-ce-26.2.4-linux-aarch64.tar.gz}
JDK=${QA_LINUX_JDK:-$QA/qa-linux-jdk21}
IMAGE=${QA_IMAGE:-sqlghost-isolated:1}
Q=${QUALIFIER:-$(date -u +%Y%m%d%H%M)}
VER=$(sed -n 's/^Bundle-Version: \(.*\)\.qualifier/\1/p' VerticalTabs/META-INF/MANIFEST.MF)
./build.sh compile
OUT=build/p2; rm -rf build/p2src build/bundle "$OUT"; mkdir -p build/p2src/plugins build/p2src/features build/bundle "$OUT"
cp -R build/classes/. build/bundle/
cp -R VerticalTabs/icons VerticalTabs/schema VerticalTabs/plugin.xml build/bundle/
mkdir -p build/bundle/META-INF && cp LICENSE build/bundle/LICENSE.txt && cp NOTICE.md build/bundle/NOTICE.md
[[ -n ${DIAG:-} ]] && echo "diagnostic build" > build/bundle/diagnostics.on # see Diagnostics.java
sed "s/\.qualifier/.$Q/" VerticalTabs/META-INF/MANIFEST.MF > build/manifest.mf
jar --create --file "build/p2src/plugins/com.abapblog.verticaltabs_$VER.$Q.jar" --manifest build/manifest.mf -C build/bundle .
mkdir -p build/feat && sed "s/\.qualifier/.$Q/" "VerticalTabs Feature/feature.xml" > build/feat/feature.xml
jar --create --file "build/p2src/features/com.abapblog.verticaltabs.feature_$VER.$Q.jar" -C build/feat feature.xml
cat > build/category.xml <<XML
<?xml version="1.0" encoding="UTF-8"?>
<site>
  <feature id="com.abapblog.verticaltabs.feature" version="$VER.$Q"><category name="workspacetabs"/></feature>
  <category-def name="workspacetabs" label="Workspace Tabs for DBeaver"/>
</site>
XML
docker run --rm --label dev.workspacetabs.test=1 -v "$TGZ:/in/dbeaver.tar.gz:ro" -v "$JDK:/jdk:ro" -v "$PWD/build:/work" "$IMAGE" bash -c '
  set -e; mkdir -p /tmp/app && tar xzf /in/dbeaver.tar.gz -C /tmp/app && A=/tmp/app/dbeaver
  export JAVA_HOME=/jdk PATH=/jdk/bin:$PATH
  pub() { $A/dbeaver -nosplash -consoleLog -data /tmp/ws "$@" -vmargs -Declipse.p2.mirrors=false; }
  pub -application org.eclipse.equinox.p2.publisher.FeaturesAndBundlesPublisher -metadataRepository file:/work/p2 -artifactRepository file:/work/p2 -source /work/p2src -compress -publishArtifacts
  pub -application org.eclipse.equinox.p2.publisher.CategoryPublisher -metadataRepository file:/work/p2 -categoryDefinition file:/work/category.xml -categoryQualifier'
ZIP="build/workspace-tabs-update-site-$VER.$Q.zip"
(cd "$OUT" && jar --create --no-manifest --file "../../$ZIP" . ) 2>/dev/null || (cd "$OUT" && zip -qr "../../$ZIP" .)
ls -la "$OUT" "$ZIP"
