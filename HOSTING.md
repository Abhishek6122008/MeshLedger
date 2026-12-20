# MeshLedger public demo

Use a separate, empty Neon Free project exclusively for simulated data. Choose the same region as Render where possible. Leave scale to zero enabled. In Neon Console → Connect select a dedicated empty demo database and its owner on the same branch for both URLs. Copy the PostgreSQL connection string once with pooling enabled and once with pooling disabled. Never paste either URL into Pages, Git, build arguments, logs or screenshots.

In Render → New → Web Service connect MeshLedger, branch `main`, runtime Docker, root left blank, Dockerfile path `./Dockerfile.render`, context `.`. The original Dockerfile and Compose stack are for trusted development only. The hosted image forces `neon,hosted` in that order. Set these variables only on Render.

| Name | Value |
|---|---|
| DATABASE_URL | Secret pooled PostgreSQL URL (hostname contains -pooler) for application traffic |
| DATABASE_URL_UNPOOLED | Secret direct PostgreSQL URL for Liquibase on the same endpoint and database |
| PAGES_ORIGIN | Exact production Pages HTTPS origin, without trailing slash |
| PORT | Render default 10000, automatically supplied |

Leave SPRING_DATASOURCE_URL, SPRING_PROFILES_ACTIVE, LIQUIBASE_CONTEXTS and all other Spring overrides unset. Remove the old NEON_HOST, NEON_DATABASE, NEON_USER and NEON_PASSWORD settings. Do not use a database previously migrated without the demo context. JDBC verifies the certificate and hostname using Java's trust store. Hikari opens up to three connections. Liquibase seeds four simulated accounts. No Redis, Gratis, Kafka, disk or permanent signing key is required. Restarting rotates the demo key and discards in-memory state. Only PostgreSQL persists. Health checks test HTTP liveness without waking Neon. A successful demo also tests database access and packet creation. It never uploads or settles a packet. Full simulation, settlement, case management and investigator APIs stay local. The hosted filter returns 403 for GET /api/books even with the correct Origin. The nightly close is disabled for this preview.

## Dashboard and rollout

1. After approval and push, choose a Cloudflare Pages project name. Use its expected https://NAME.pages.dev origin for PAGES_ORIGIN. If the assigned name differs, update Render and redeploy. No preview origins or wildcards.
2. In the Render service above select Free (512 MB), one instance, health check path `/healthz`, auto-deploy Off. Leave build and start command overrides blank. Add no disks, workers or paid services. Deploy and copy the assigned HTTPS origin ending in .onrender.com. Visit /healthz for {"ok":true}. The backend root deliberately returns 403.
3. Cloudflare Workers & Pages → Create → Pages → Connect to Git. Select this repo and the same production branch as Render. Framework None, root repository default, build command `node pages.mjs`, output directory `public`. Set production build variable `API_ORIGIN` to that Render origin without trailing slash. No other Pages variables. This value becomes public. Deploy. Rebuild Pages if the backend hostname changes.
4. Visit the production Pages URL and click once. Expect a waking message followed by the result. If unavailable, check origin spelling, Render logs and remaining quotas. Requests use GET /demo. Origin checks restrict browsers but can be spoofed. The API accepts no user-selected operation or data and admits two demo runs per second globally. No uptime bots or automatic page-load polling.

## Cost and verification

Keep both services in one free workspace with no payment method or paid upgrades. Render sleeps after 15 idle minutes and shares 750 running hours per calendar month across the workspace. Two always-awake services would need 1,488 hours in a 31-day month. Even one visit can cost 15 minutes per service. Monitor usage, bandwidth, build minutes and Neon allowances. Suspend inactive demos manually if needed. Public traffic can exhaust allowances and interrupt service. There is no guaranteed always-on zero-cost deployment.

Use the CI Java version and run `./mvnw -B verify`, then `bash smoke.sh` with Docker, Node 20+, Python 3, curl and OpenSSL. Smoke tests build the Pages assets in a temporary directory, exercise the UI states and start the app in a temporary container capped at 512 MiB. The test requires keytool and uses isolated local PostgreSQL with a temporary TLS certificate and two DNS aliases for the same server. Only Neon provides the actual pooling layer. See [database profiles](docs/neon.md). To build Pages locally run `API_ORIGIN=https://NAME.onrender.com node pages.mjs` with the actual service name.

See [Render Free](https://render.com/docs/free), [Cloudflare Pages builds](https://developers.cloudflare.com/pages/configuration/build-configuration/) and [Neon plans](https://neon.com/pricing).
