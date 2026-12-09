#!/usr/bin/env bash
# Build, test and package the Workspace Tabs plug-in without Maven/Tycho.
#   ./build.sh compile      compile plug-in sources against an installed DBeaver/Eclipse
#   ./build.sh test         headless JUnit tests (pure-Java core)
#   ./build.sh jar          bundle jar -> build/dev.workspacetabs... (see PLUGIN_ID)
# Environment: DBEAVER_PLUGIN_DIR (default: macOS app), JAVA_HOME (JDK 21), M2 (default ~/.m2/repository)
set -euo pipefail
cd "$(dirname "$0")"
PLUGINS=${DBEAVER_PLUGIN_DIR:-/Applications/DBeaver.app/Contents/Eclipse/plugins}
M2=${M2:-$HOME/.m2/repository}
OUT=build
mkdir -p $OUT/classes $OUT/test-classes
JUNIT=$(ls $M2/org/junit/jupiter/junit-jupiter-api/5.11.4/*.jar $M2/org/junit/jupiter/junit-jupiter-engine/5.11.4/*.jar \
  $M2/org/junit/jupiter/junit-jupiter-params/5.11.4/*.jar $M2/org/junit/platform/junit-platform-{engine,commons,launcher}/1.11.4/*.jar \
  $M2/org/opentest4j/opentest4j/1.3.0/*.jar $M2/org/apiguardian/apiguardian-api/1.1.2/*.jar | grep -v sources | paste -sd: -)
compile() {
  javac --release 21 -nowarn -proc:none -cp "$PLUGINS/*" -d $OUT/classes $(find VerticalTabs/src -name '*.java')
}
case "${1:-compile}" in
  compile) compile ;;
  test)
    compile
    javac --release 21 -nowarn -proc:none -cp "$OUT/classes:$JUNIT:$PLUGINS/*" -d $OUT/test-classes \
      $(find VerticalTabs/test -name '*.java') tools/TestRunner.java
    java -cp "$OUT/test-classes:$OUT/classes:$JUNIT:$PLUGINS/*" TestRunner "${2:-com.abapblog}" ;;
  *) echo "unknown target"; exit 2 ;;
esac
