#!/usr/bin/env bash
# Run against fresh local demo data only. Requires a verified jar and JAVA_HOME pointing at JDK 17.
set -euo pipefail
cd "$(dirname "$0")/.."
export PATH="${JAVA_HOME:?set JAVA_HOME to JDK 17}/bin:$PATH"
./mvnw -q dependency:build-classpath -Dmdep.outputFile=target/device.cp -Dmdep.includeScope=runtime
cp="target/classes:$(cat target/device.cp)"
javac -proc:none -cp "$cp" -d target/device bench/DeviceRun.java
if [[ ${1:-} == ring ]]; then
  exec java -cp "target/device:$cp" DeviceRun ring
fi
: "${GRATIS_IMAGE:?set GRATIS_IMAGE to a local image tag}"
server=
cleanup() {
  if [[ -n "$server" ]]; then docker rm -f "$server" >/dev/null; fi
  server=
}
trap cleanup EXIT
for run in {1..5}; do
  for mode in off memory gratis; do
    if [[ "$mode" == gratis ]]; then
      server=$(docker run -d -p 127.0.0.1::6379 "$GRATIS_IMAGE")
      export UPI_MESH_RISK_GRATIS_URL="redis://$(docker port "$server" 6379/tcp)"
    fi
    java -cp "target/device:$cp" DeviceRun "$mode"
    cleanup
  done
done
