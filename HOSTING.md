# MeshLedger public demo

Use a separate, empty Neon Free project exclusively for simulated data. Choose the same region as Render where possible. Leave scale to zero enabled. In Neon Console → Connect select a dedicated empty demo database and its owner on the same branch for both URLs. Copy the PostgreSQL connection string once with pooling enabled and once with pooling disabled. Never paste either URL into Pages, Git, build arguments, logs or screenshots.

In Render → New → Web Service connect MeshLedger, branch `main`, runtime Docker, root left blank, Dockerfile path `./Dockerfile.render`, context `.`. The original Dockerfile and Compose stack are for trusted development only. The hosted image forces `neon,hosted` in that order. Set these variables only on Render.

| Name | Value |
|---|---|
| DATABASE_URL | Secret pooled PostgreSQL URL (hostname contains -pooler) for application traffic |
| DATABASE_URL_UNPOOLED | Secret direct PostgreSQL URL for Liquibase on the same endpoint and database |
| PAGES_ORIGIN | Exact production Worker HTTPS origin, without trailing slash |
| PORT | Render default 10000, automatically supplied |

Leave SPRING_DATASOURCE_URL, SPRING_PROFILES_ACTIVE, LIQUIBASE_CONTEXTS and all other Spring overrides unset. Remove the old NEON_HOST, NEON_DATABASE, NEON_USER and NEON_PASSWORD settings. Do not use a database previously migrated without the demo context. JDBC verifies the certificate and hostname using Java's trust store. Hikari opens up to three connections. Liquibase seeds four simulated accounts. No Redis, Gratis, Kafka, disk or permanent signing key is required. Restarting rotates the demo key and discards in-memory state. Only PostgreSQL persists. Health checks test HTTP liveness without waking Neon. The fixed preview tests database access and packet creation. The session playground simulates uploads without writing to PostgreSQL. Full simulation, settlement, case management and investigator APIs stay local. The hosted filter returns 403 for GET /api/books even with the correct Origin. The nightly close is disabled for this preview.

## Existing Worker and Render rollout

1. Keep the current Render Free service on `main`, one 512 MiB instance, Docker settings above, health path `/healthz`, auto-deploy off. Keep `PAGES_ORIGIN=https://meshledger.abhishek-6122008.workers.dev`. Retain all other current settings. Select Manual Deploy → Deploy latest commit after validation. Check `https://meshledger-demo.onrender.com/healthz`.
2. In the existing Cloudflare Worker `meshledger`, retain the domain, asset settings and production branch. Build with `API_ORIGIN=https://meshledger-demo.onrender.com node pages.mjs` from the repository root. Output is `public`. Redeploy that commit in the existing connected build. For a manual static asset upload from an authenticated checkout use `npx wrangler deploy --name meshledger --assets ./public` after the build. No new Pages project or preview origins. Only the public Render origin belongs in config.js.
3. Open [https://meshledger.abhishek-6122008.workers.dev](https://meshledger.abhishek-6122008.workers.dev) and pay ₹80, gossip, sync, replay and check the journal still has two entries. Check the separate fixed preview. Restore the prior Worker version first if rolling back both services.

## Public surface

GET /healthz and the fixed GET /demo remain available. POST /play accepts at most 160 ASCII bytes. The first field is a dash for a new session or a server-issued random bearer token. The browser keeps it in memory only. Do not share it or enter private data. A reload starts fresh. Origin checks restrict browsers but can be spoofed. The service admits at most two demo actions per second globally. At most 64 sessions live for ten minutes from creation. Expired sessions are purged on the next valid request. Restarts lose state. No background network refresh or automatic retry of writes.

PAY accepts integer amounts from ₹1 to ₹250, with ₹1,000 opening funds and 20 payments per session. GOSSIP, SYNC and REPLAY act on the current packet only. The session uses MeshSimulatorService, hybrid encryption and InMemoryIdempotencyStore. The journal is a disposable model. ATTACK verifies overlapping signed tags in separate SpendTagBooks before and after exchange. No hosted payment enters the settlement, risk or investigator APIs.

## Cost and verification

Keep both services in one free workspace with no payment method or paid upgrades. Render sleeps after 15 idle minutes and shares 750 running hours per calendar month across the workspace. Two always-awake services would need 1,488 hours in a 31-day month. Even one visit can cost 15 minutes per service. Monitor usage, bandwidth, build minutes and Neon allowances. Suspend inactive demos manually if needed. Public traffic can exhaust allowances and interrupt service. There is no guaranteed always-on zero-cost deployment.

Use the CI Java version and run `./mvnw -B verify`, then `bash smoke.sh` with Docker, Node 20+, Python 3, curl and OpenSSL. Smoke tests build the Worker assets in a temporary directory, exercise the UI states and start the app in a temporary container capped at 512 MiB. The test requires keytool and uses isolated local PostgreSQL with a temporary TLS certificate and two DNS aliases for the same server. Only Neon provides the actual pooling layer. See [database profiles](docs/neon.md). To build assets locally run `API_ORIGIN=https://NAME.onrender.com node pages.mjs` with the actual service name.

See [Render Free](https://render.com/docs/free), [Workers static assets](https://developers.cloudflare.com/workers/static-assets/) and [Neon plans](https://neon.com/pricing).

## Tour verification

With playwright-core installed and CHROME pointing to Chromium, run `node tour-errors.mjs` from the project root. It intercepts requests locally to verify failure states. For live checks, open a fresh browser context at mobile and desktop widths. Exercise Restart, Skip and Back, then finish every action. Verify Next stays disabled until the service confirms success and Back never repeats writes.
