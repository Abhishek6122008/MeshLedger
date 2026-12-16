#!/usr/bin/env bash
# From a fresh checkout, with JDK 17 and Docker. Use a fresh result directory per build.
set -euo pipefail
cd "$(dirname "$0")/.."
export PATH="${JAVA_HOME:?set JAVA_HOME to JDK 17}/bin:$PATH"
out=${OUT:-bench/results/evaluation-$(date -u +%Y%m%dT%H%M%SZ)}
mkdir -p "$(dirname "$out")"
mkdir "$out"
git rev-parse HEAD >"$out/revision"
java -version 2>"$out/java.txt"
./mvnw -B clean verify "$@" | tee "$out/verify.log"
for n in {1..5}; do
  for cls in sim.EvaluateReceiverCli sim.EvaluateServerCli sim.HeadlineCli blocklist.EvaluateBlocklistCli; do
    java -Xmx2g -Duser.language=en -cp target/meshledger-*.jar -Dloader.main="com.meshledger.$cls" \
      org.springframework.boot.loader.launch.PropertiesLauncher --out="$out/$n" >"$out/$n-$cls.log"
  done
  if ((n > 1)); then diff -qr "$out/1" "$out/$n"; fi
done
grep 'us$' "$out/"*ServerCli.log
grep -E '^seed|^  (protocol|blocklist )' "$out/1-sim.HeadlineCli.log"
echo "Results in $out"
