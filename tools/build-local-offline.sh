#!/bin/sh
# Cached POCO build without Gradle/Kotlin daemon listening ports.
# Ordinary connected builds and arbitrary Debian commands remain unchanged.
set -eu
cd "$(dirname "$0")/.."
E="${POCO_ENVIRONMENT_DIR:-$HOME/AI-Workspace/Environments}"
export GRADLE_USER_HOME="${GRADLE_USER_HOME:-$E/gradle-home}"
# A clean checkout intentionally excludes the ADB jars/AARs. Restore the
# already verified local artifacts, then use the existing upstream fetch/check.
adb_cache="${POCO_ADB_DEPENDENCY_CACHE:-$E/adb-dependencies}"
mkdir -p app/libs/adb
while read -r digest artifact; do
  cached="$adb_cache/${artifact##*/}"
  if [ ! -e "$artifact" ] && [ -f "$cached" ] &&
     printf '%s  %s\n' "$digest" "$cached" | sha256sum -c --status; then
    cp "$cached" "$artifact"
  fi
done < adb.sha256
bash tools/prepare-adb.sh
export PATH="$E/node24/node_modules/.bin:$PATH"
export POCO_NATIVE_PAYLOAD="${POCO_NATIVE_PAYLOAD:-$E/poco-native-463d499}"
stage="${POCO_BUILD_PAYLOAD:-$E/poco-payload}"
if [ -z "${POCO_CODEX_ARCHIVE:-}" ] && [ -f "$E/codex-android-0.180.0-poco-hostfix-run9.tar.gz" ]; then
  export POCO_CODEX_ARCHIVE="$E/codex-android-0.180.0-poco-hostfix-run9.tar.gz"
fi
if [ -z "${POCO_CLAUDE_ARCHIVE:-}" ] && [ -f "$E/claude-android-2.1.357.tar.gz" ]; then
  export POCO_CLAUDE_ARCHIVE="$E/claude-android-2.1.357.tar.gz"
fi
npm_config_offline=true python3 embedded/prepare.py "$stage"
version=$(sed -n 's/.*gradle-\([0-9.]*\)-bin.zip.*/\1/p' gradle/wrapper/gradle-wrapper.properties)
launcher=$(find "$GRADLE_USER_HOME/wrapper/dists" -name "gradle-launcher-$version.jar" -print -quit)
test -f "$launcher"
agent="$(dirname "$launcher")/agents/gradle-instrumentation-agent-$version.jar"
# Match the cached distribution's launcher JVM to this project's Gradle JVM.
# Retain Gradle's own instrumentation agent; no Java security changes.
jvmargs=$(sed -n 's/^org.gradle.jvmargs=//p' gradle.properties)
exec java \
 --add-opens=java.base/java.util=ALL-UNNAMED \
 --add-opens=java.base/java.lang=ALL-UNNAMED \
 --add-opens=java.base/java.lang.invoke=ALL-UNNAMED \
 --add-opens=java.prefs/java.util.prefs=ALL-UNNAMED \
 --add-opens=java.base/java.nio.charset=ALL-UNNAMED \
 --add-opens=java.base/java.net=ALL-UNNAMED \
 --add-opens=java.base/java.util.concurrent.atomic=ALL-UNNAMED \
 $jvmargs -Duser.country -Duser.language=en -Duser.variant \
 -javaagent:"$agent" -cp "$launcher" org.gradle.launcher.GradleMain \
 --offline --no-daemon -Pkotlin.compiler.execution.strategy=in-process \
 -PpocoEmbeddedDir="$stage" -Pandroid.aapt2FromMavenOverride="$E/bin/aapt2" "$@"
