#!/bin/bash
# usage: run.sh ref|server <out-dir> <samples-list-file>
# ref: Report Designer 11's own classes and jars; server: the ported classes on the :8090 server's engine jars.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
JAVA="${JAVA:-/Library/Java/JavaVirtualMachines/jdk-21.0.9.jdk/Contents/Home/bin/java}"
PRD="${PRD:-/Applications/Pentaho/design-tools/report-designer}"
SRV_LIB="${SRV_LIB:-$HOME/Downloads/pentaho-server/tomcat/webapps/pentaho/WEB-INF/lib}"
OPENS=(--add-opens=java.base/sun.net.www.protocol.jar=ALL-UNNAMED --add-opens=java.base/java.lang=ALL-UNNAMED --add-opens=java.base/java.io=ALL-UNNAMED --add-opens=java.base/java.util=ALL-UNNAMED)
SAMPLES=(); while IFS= read -r l; do SAMPLES+=("$l"); done < "$3"
if [ "$1" = ref ]; then CP="$HERE/build/ref:$PRD/lib/*:$PRD/resources"; else CP="$HERE/build/server:$SRV_LIB/*"; fi
exec "$JAVA" -Djava.awt.headless=true "${OPENS[@]}" -cp "$CP" proto.Dump "$2" "${SAMPLES[@]}"
