#!/usr/bin/env bash
set -euo pipefail
origin=https://example.pages.dev
name=demo-test-$(openssl rand -hex 8)
work=$(mktemp -d)
cleanup() {
  rm -rf -- "$work"
  docker rm -fv "$name" "$name-db" >/dev/null 2>&1 || true
  docker network rm "$name" >/dev/null 2>&1 || true
}
trap cleanup EXIT
mkdir "$work/public"
cp pages*.mjs "$work/"
node --check public/lab.js
cp public/demo.js public/lab.js "$work/public/"
(cd "$work" && API_ORIGIN=https://demo.onrender.com node pages.mjs && node pages-test.mjs)
image=mesh-hosted
docker build -f Dockerfile.render -t "$image" .
docker network create "$name"
# Exercise the hosted profiles and verify-full against local test DNS aliases.
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=db.test \
  -addext 'subjectAltName=DNS:db.test,DNS:db-pooler.test' \
  -out "$work/server.crt" -keyout "$work/server.key" 2>/dev/null
keytool -importcert -noprompt -alias smoke -file "$work/server.crt" \
  -keystore "$work/trust.jks" -storetype JKS -storepass changeit
chmod 644 "$work/trust.jks"
export POSTGRES_PASSWORD=$(openssl rand -hex 24)
docker run -d --name "$name-db" --network "$name" --network-alias db.test --network-alias db-pooler.test \
  -v "$work/server.key:/server.key:ro" -v "$work/server.crt:/server.crt:ro" -e POSTGRES_PASSWORD postgres:18-alpine sh -ec '
    cp /server.key /tmp/server.key
    chown postgres /tmp/server.key
    chmod 600 /tmp/server.key
    exec docker-entrypoint.sh postgres -c ssl=on -c ssl_cert_file=/server.crt -c ssl_key_file=/tmp/server.key'
export DATABASE_URL="postgresql://postgres:$POSTGRES_PASSWORD@db-pooler.test/postgres"
export DATABASE_URL_UNPOOLED="postgresql://postgres:$POSTGRES_PASSWORD@db.test/postgres"
opts=(--network "$name" -e DATABASE_URL -e DATABASE_URL_UNPOOLED
  -v "$work/trust.jks:/trust.jks:ro" -e JAVA_TOOL_OPTIONS=-Djavax.net.ssl.trustStore=/trust.jks)
docker run -d --name "$name" --memory=512m --memory-swap=512m -p 127.0.0.1::10001 \
  -e PORT=10001 -e PAGES_ORIGIN="$origin" "${opts[@]}" "$image"
base=http://$(docker port "$name" 10001/tcp)
for i in {1..90}; do
  if curl -fs --max-time 2 "$base/healthz" | grep -q '"ok":true'; then break; fi
  sleep 1
done
curl -fsS "$base/healthz" | grep -q '"ok":true'
curl -fsSi -H "Origin: $origin" "$base/demo" | python3 -c '
import json,sys
headers, body = sys.stdin.buffer.read().decode().split("\r\n\r\n",1)
assert "access-control-allow-origin: https://example.pages.dev" in headers.lower()
result=json.loads(body)["result"]
assert result.startswith("4 demo accounts") and "Encrypted preview" in result'
status() { curl -sS -o /dev/null -w '%{http_code}' "$@"; }
test "$(status "$base/demo" -H 'Origin: https://evil.example')" = 403
test "$(status "$base/demo" -X POST -H "Origin: $origin")" = 405
test "$(status "$base/demo")" = 403
for route in api/books api/accounts api/mesh/reset mcp h2-console; do
  test "$(status "$base/$route" -H "Origin: $origin")" = 403
done
docker logs "$name" 2>&1 | grep -F '2 profiles are active: "neon", "hosted"' >/dev/null
docker stats --no-stream --format '{{.MemUsage}}' "$name"
python3 play-test.py "$base" "$origin"
