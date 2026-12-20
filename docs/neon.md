# Spring Boot with Neon

Choose the profile that matches the deployment. The standard Dockerfile and Java 17 jar default to H2.

| Spring profile | Database | Settings |
| --- | --- | --- |
| Default | In-memory H2 | No setup |
| `postgres` | Local PostgreSQL | `POSTGRES_HOST`, `POSTGRES_PORT`, `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD` |
| `neon` | Neon PostgreSQL | `DATABASE_URL` for pooled traffic and `DATABASE_URL_UNPOOLED` for direct Liquibase access |
| `neon,hosted` | Restricted Render demo | Same two URLs, dedicated empty demo database and `PAGES_ORIGIN` |

For the public demo follow [HOSTING.md](../HOSTING.md). Dockerfile.render sets both profiles on the command line and enables demo seeding. Test with GET /healthz and GET /demo from the allowed origin. GET /api/books must return 403.

For private use set `SPRING_PROFILES_ACTIVE=neon` and inject both PostgreSQL URLs from the deployment secret store. Use the same branch and database for both. The profile verifies the TLS certificate and hostname with Java's trust store. It disables the H2 console and limits each replica to three pooled connections.

Startup applies pending Liquibase changes and validates the schema. The default Neon context excludes demo accounts. Use `LIQUIBASE_CONTEXTS=demo` only on an isolated demo database. The standard app exposes simulator and investigator APIs. Keep it private. The restricted public demo uses its own hosting configuration.

## Test the private profile on a branch

The CLI's ignored `.env.local` targets the linked branch, which may be production. Spring Boot does not automatically export that file. With Node 24 and Java 17, pull the test branch variables separately and pass them to the jar.

```sh
umask 077
neon env pull --branch "${TEST_BRANCH:?Set a test branch name}" --file .env.neon-test
./mvnw package -DskipTests
node --env-file=.env.neon-test -e 'require("child_process").execFileSync("java",["-jar",process.argv[1],"--spring.profiles.active=neon","--server.address=127.0.0.1"],{stdio:"inherit"})' target/meshledger-*.jar
```

Check `GET /api/books` for HTTP 200 and restart against the same branch. Liquibase should report zero new changes. Remove the test env file when finished.
