#!/usr/bin/env bash
# Compiles every main, test and dev source with javac against the Maven classpath.
#
# Use this instead of "mvn compile" while "quarkus:dev" runs. Dev mode writes fresh class
# files into target/classes, so Maven sees the class files as newer than the sources and
# skips compilation. A broken build then reports success.
set -euo pipefail
cd "$(dirname "$0")/.."
CP_FILE="${TMPDIR:-/tmp}/portal-cp-test.txt"
if [ ! -s "$CP_FILE" ] || [ pom.xml -nt "$CP_FILE" ]; then
  mvn -q dependency:build-classpath -Dmdep.outputFile="$CP_FILE" -Dmdep.includeScope=test >/dev/null
fi
# target/classes is not on the class path: a class file of a deleted source would hide the fault.
CP="$(cat "$CP_FILE")"
OUT=$(mktemp -d); trap 'rm -rf "$OUT"' EXIT

GENERATED=$(find target/generated-sources -name '*.java' 2>/dev/null || true)
if [ -z "$GENERATED" ]; then
  echo "No generated sources in target/generated-sources. Run: mvn generate-sources" >&2
  exit 1
fi
MAIN="$(find src/main/java -name '*.java') $GENERATED"
# -proc:none keeps the Quarkus annotation processors out; this checks types, not wiring.
javac -proc:none -nowarn -d "$OUT/main" -cp "$CP" $MAIN
echo "main OK ($(echo "$MAIN" | wc -w) files)"

# The test endpoint in src/dev/java uses the interaction doubles of src/test/java, and some
# tests use the endpoint classes. Thus the two folders compile together.
TEST=$(find src/test/java src/dev/java -name '*.java')
javac -proc:none -nowarn -d "$OUT/test" -cp "$OUT/main:$CP" $TEST
echo "test and dev OK ($(echo "$TEST" | wc -w) files)"
