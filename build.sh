#!/usr/bin/env bash
# SPDX-FileCopyrightText: 2026 CrossWalk Data
# SPDX-License-Identifier: LicenseRef-CrossWalk-Proprietary
# Builds the backend jar + web app and assembles dist/studio-reporting (+ zip).
# Needs pentaho-studio-common next to this repo: its jar installed (cd java && mvn install) and its
# web package checked out (linked as @studio/common).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
PENTAHO_LIB="${PENTAHO_LIB:-$HOME/Downloads/pentaho-server/tomcat/webapps/pentaho/WEB-INF/lib}"
PENTAHO_VERSION="${PENTAHO_VERSION:-$(ls "$PENTAHO_LIB" | sed -n 's/^pentaho-platform-core-\(.*\)\.jar$/\1/p' | head -1)}"
JACKSON_VERSION="${JACKSON_VERSION:-$(ls "$PENTAHO_LIB" | sed -n 's/^jackson-databind-\(.*\)\.jar$/\1/p' | head -1)}"
GUAVA_VERSION="${GUAVA_VERSION:-$(ls "$PENTAHO_LIB" | sed -n 's/^guava-\(.*\)\.jar$/\1/p' | head -1)}"
FAILUREACCESS_VERSION="${FAILUREACCESS_VERSION:-$(ls "$PENTAHO_LIB" | sed -n 's/^failureaccess-\(.*\)\.jar$/\1/p' | head -1)}"
MVN_SETTINGS="${MVN_SETTINGS:-$ROOT/../maven-config/settings.xml}"
# The studio-common version to bundle: the sibling checkout's VERSION (0.1.0 for one from before VERSION existed).
COMMON_VERSION="${COMMON_VERSION:-$(tr -d ' \t\r\n' 2>/dev/null < "$ROOT/../pentaho-studio-common/VERSION" || echo 0.1.0)}"
COMMON_JAR="${COMMON_JAR:-$HOME/.m2/repository/org/pentaho/studio/studio-common/$COMMON_VERSION/studio-common-$COMMON_VERSION.jar}"
JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 21 2>/dev/null || true)}"
export JAVA_HOME

if [[ "${SKIP_BACKEND:-0}" != "1" ]]; then
  (cd "$ROOT/backend" && mvn -q -B ${MVN_SETTINGS:+-s "$MVN_SETTINGS"} -Dpentaho.lib="$PENTAHO_LIB" \
    -Dpentaho.version="$PENTAHO_VERSION" -Djackson.version="$JACKSON_VERSION" -Dguava.version="$GUAVA_VERSION" -Dfailureaccess.version="$FAILUREACCESS_VERSION" -Dstudio-common.version="$COMMON_VERSION" package)
fi
if [[ "${SKIP_WEB:-0}" != "1" ]]; then
  (cd "$ROOT/frontend" && npm run -s build)
fi

OUT="$ROOT/dist/studio-reporting"
rm -rf "$OUT" && mkdir -p "$OUT/lib" "$OUT/resources/web"
cp "$ROOT/plugin/plugin.xml" "$ROOT/plugin/plugin.spring.xml" "$OUT/"
# The New menu labels (overlay resource bundle: content/studio-reporting/resources/messages[_<lang>].properties, CWBA-54)
cp "$ROOT"/plugin/resources/messages*.properties "$OUT/resources/"
cp "$ROOT/backend/target/studio-reporting-backend.jar" "$COMMON_JAR" "$OUT/lib/"
cp -R "$ROOT/frontend/dist/." "$OUT/resources/web/"
# CWBA-1287: platform-access ships once, in the server's WEB-INF/lib; a copy in the plugin's lib would load a second
# PlatformBridge class. Fail when lib/ holds the jar, or any jar with its classes.
for j in "$OUT"/lib/*.jar; do
  case "$(basename "$j")" in platform-access*.jar) echo "ERROR: $j must not be bundled (platform-access is the server's)" >&2; exit 1;; esac
  if unzip -Z1 "$j" | grep '^com/crosswalkdata/platform/access/' >/dev/null; then
    echo "ERROR: $j holds com/crosswalkdata/platform/access (platform-access is the server's)" >&2; exit 1
  fi
done
# The plugin's manifest, so the server reads the permissions its items need (CWBA-1116: the reporting runtime's), with
# this build's version and the studio-common version it carries.
python3 - "$ROOT/helix-plugin.json" "$OUT/helix-plugin.json" "$(tr -d ' \t\r\n' < "$ROOT/VERSION")" "${COMMON_VERSION:-}" <<'PY'
import json, sys
src, out, version, common = sys.argv[1:5]
m = json.load(open(src, encoding="utf-8"))
m["version"] = version
for b in m.get("provides", {}).get("bundles", []):
    if b.get("id") == "studio-common" and common:
        b["version"] = common
open(out, "w", encoding="utf-8").write(json.dumps(m, indent=2, ensure_ascii=False) + "\n")
PY
# version.xml (the Pentaho plugin convention) says which build is installed: VERSION, branch and commit.
VERSION="$(tr -d ' \t\r\n' < "$ROOT/VERSION")"
BUILD_BRANCH="${BUILD_BRANCH:-$(git -C "$ROOT" rev-parse --abbrev-ref HEAD 2>/dev/null || echo local)}"
BUILD_ID="${BUILD_ID:-$(git -C "$ROOT" rev-parse --short HEAD 2>/dev/null || echo local)}"
printf '<?xml version="1.0" encoding="UTF-8"?>\n<version branch="%s" buildId="%s">%s</version>\n' \
  "$BUILD_BRANCH" "$BUILD_ID" "$VERSION" > "$OUT/version.xml"
(cd "$ROOT/dist" && rm -f studio-reporting.zip && zip -qr studio-reporting.zip studio-reporting)
echo "Assembled $OUT and dist/studio-reporting.zip"
