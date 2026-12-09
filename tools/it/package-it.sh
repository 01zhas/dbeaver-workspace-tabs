#!/usr/bin/env bash
# Builds the (never shipped) integration-test bundle into its own p2 repository: build/p2it
set -euo pipefail
cd "$(dirname "$0")/../.."
export JAVA_HOME=${JAVA_HOME:-/opt/homebrew/opt/openjdk@21} PATH="${JAVA_HOME}/bin:$PATH"
QA=${QA_TOOLS:-$HOME/Projects/dbeaver-sql-autocomplete/build}
TGZ=${DBEAVER_TGZ:-$QA/qa-tools/dbeaver-ce-26.2.4-linux-aarch64.tar.gz}
JDK=${QA_LINUX_JDK:-$QA/qa-linux-jdk21}
IMAGE=${QA_IMAGE:-sqlghost-isolated:1}
PLUGINS=${DBEAVER_PLUGIN_DIR:-/Applications/DBeaver.app/Contents/Eclipse/plugins}
./build.sh compile
rm -rf build/it-classes build/itsrc build/p2it build/it-bundle; mkdir -p build/it-classes build/itsrc/plugins build/itsrc/features build/p2it build/it-bundle build/it-feat
javac --release 21 -nowarn -proc:none -cp "build/classes:$PLUGINS/*" -d build/it-classes $(find itest/src -name '*.java')
cp -R build/it-classes/. build/it-bundle/; cp itest/plugin.xml build/it-bundle/
sed "s/\.qualifier/.0/" itest/META-INF/MANIFEST.MF > build/it-manifest.mf
jar --create --file build/itsrc/plugins/com.abapblog.verticaltabs.it_1.0.0.0.jar --manifest build/it-manifest.mf -C build/it-bundle .
cat > build/it-feat/feature.xml <<XML
<?xml version="1.0" encoding="UTF-8"?>
<feature id="com.abapblog.verticaltabs.it.feature" label="Workspace Tabs integration tests" version="1.0.0.0">
  <plugin id="com.abapblog.verticaltabs.it" version="0.0.0"/>
</feature>
XML
jar --create --file build/itsrc/features/com.abapblog.verticaltabs.it.feature_1.0.0.0.jar -C build/it-feat feature.xml
docker run --rm --label dev.workspacetabs.test=1 -v "$TGZ:/in/dbeaver.tar.gz:ro" -v "$JDK:/jdk:ro" -v "$PWD/build:/work" "$IMAGE" bash -c '
  set -e; mkdir -p /tmp/app && tar xzf /in/dbeaver.tar.gz -C /tmp/app
  /tmp/app/dbeaver/dbeaver -nosplash -consoleLog -data /tmp/ws -application org.eclipse.equinox.p2.publisher.FeaturesAndBundlesPublisher \
    -metadataRepository file:/work/p2it -artifactRepository file:/work/p2it -source /work/itsrc -compress -publishArtifacts -vmargs -Declipse.p2.mirrors=false' | tail -3
