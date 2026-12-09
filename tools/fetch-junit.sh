#!/usr/bin/env bash
# Downloads the JUnit jars build.sh expects into the Maven-layout cache (CI only).
set -euo pipefail
M2=${M2:-$HOME/.m2/repository}
get() { # group artifact version
  local d="$M2/${1//.//}/$2/$3" f="$2-$3.jar"
  mkdir -p "$d"; [ -f "$d/$f" ] || curl -fsSL "https://repo1.maven.org/maven2/${1//.//}/$2/$3/$f" -o "$d/$f"
}
for a in api engine params; do get org.junit.jupiter junit-jupiter-$a 5.11.4; done
for a in engine commons launcher; do get org.junit.platform junit-platform-$a 1.11.4; done
get org.opentest4j opentest4j 1.3.0
get org.apiguardian apiguardian-api 1.1.2
