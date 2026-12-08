# Payment Gateway (Java)

Spring Boot implementation of the Payment Gateway challenge. It validates merchant payment requests, durably records each request with a transactional outbox, authorizes normal requests synchronously, and returns a masked payment response (only the last 4 card digits).

## Hosted environments

The project is deployed at these public URLs:

| Environment | URL | What it is |
|---|---|---|
| Remote OpenCode | https://xoo.air1.pp.ua | Web entry point for the remote coding session |
| Remote workstation | https://xod.air1.pp.ua | Remote development workstation |
| Remote server | https://xos.air1.pp.ua | Remote server hosting the deployed stack |
| Payment Gateway (production) | https://xo-9090.air1.pp.ua | Production gateway API, Swagger UI, and actuator endpoints |
| Request simulator | https://xoe.air1.pp.ua | Front end for sending test payment requests to the gateway |
| Monitoring dashboard | https://xog.air1.pp.ua | Grafana dashboards for metrics, latency, and payment outcomes |

See [`docs/packaging-and-hosting.md`](docs/packaging-and-hosting.md) for how the stack is built and deployed, and [`docs/observability.md`](docs/observability.md) for what the dashboard shows.

## Documentation

The README is the entry point; detailed notes are split by topic:

| Topic | Doc |
|---|---|
| API Design | [`docs/api-design.md`](docs/api-design.md) |
| Code Design | [`docs/code-design.md`](docs/code-design.md) |
| Testing | [`docs/testing.md`](docs/testing.md) |
| Packaging / Hosting | [`docs/packaging-and-hosting.md`](docs/packaging-and-hosting.md) |
| Observability | [`docs/observability.md`](docs/observability.md) |
| Documentation | This README + `docs/*` + OpenAPI spec (`src/main/resources/openapi/*.yaml`) |

## Quick start

Requirements: JDK 17, Docker.

```bash
# run tests (no external DB/bank needed; uses H2)
./gradlew test

# One-time key generation: save this output as PAYMENT_OUTBOX_ENCRYPTION_KEY
# in a private .env file or secret store, then keep that same key across restarts.
openssl rand -base64 32

# start local dependencies + gateway + Prometheus
docker compose up -d --build
```

Services (Docker/production profile):
- Gateway: http://localhost:9090
- Swagger UI: http://localhost:9090/swagger-ui/index.html
- OpenAPI: http://localhost:9090/openapi/payment-gateway.yaml
- Prometheus: http://localhost:9191 (scrapes `/actuator/prometheus`)
- Grafana: http://localhost:3000 (admin/admin, pre-provisioned Prometheus datasource + dashboard)
- Bank simulator: http://localhost:8080 (Mountebank admin http://localhost:2525)

For local dev against Docker Postgres/bank simulator:

```bash
docker compose up -d postgres bank_simulator
./gradlew bootRun   # dev profile, http://127.0.0.1:8090
```

## API (summary)

The contract is defined in `src/main/resources/openapi/payment-gateway.yaml` (source of truth). Models are generated at build time.

- `POST /payment` - validate, transactionally store a payment and outbox task, then call the bank. Requires `Idempotency-Key`; returns `201` with `Authorized` or `Declined`. If the bank is unavailable, the payment stays `Init` and a scheduled worker retries.
- `GET /payment/{id}` - retrieve a stored payment. Returns `200`, `400` for invalid UUID, `404` when not found.

Most invalid input returns `400` without persistence or bank traffic. When the card-number format alone is invalid, the gateway stores a `Rejected` payment and returns its ID/status with `400`; it creates no outbox task and stores no card number. Reusing an idempotency key returns its original payment. The worker starts polling one minute after startup, then polls once per minute with up to 15 seconds of random jitter, retries bank failures, and reclaims tasks after their lease expires. Payment and outbox state updates are committed transactionally; full card number and CVV are encrypted at rest.

The Payment Console's **Delay outbox authorization for the demo** checkbox sends
`X-Mock-Outbox-Delay: true`. That request returns `Init` without a synchronous bank call, and its
outbox row is left for the regular scheduled worker to authorize on a later poll.

See [`docs/api-design.md`](docs/api-design.md) and [`docs/code-design.md`](docs/code-design.md) for the lifecycle, transaction, lease, and retry details.

## Local development

`application.properties` sets `spring.profiles.default=dev`, so a normal local start uses
`application-dev.properties`. Dev and production use the same PostgreSQL server; only the
database name differs. Start PostgreSQL (and optionally the bank simulator) with Compose:

```bash
docker compose up -d postgres bank_simulator
```

Then run the application:

```bash
./gradlew bootRun
```

The app starts on `http://127.0.0.1:8090` and connects to the `payment_dev` database on
`localhost:5432`.

## Database

Dev and production share one PostgreSQL server (`postgres:16-alpine`), one user and one password;
only the database name differs:

| Profile | Database | Connection |
| --- | --- | --- |
| `dev` | `payment_dev` | `jdbc:postgresql://localhost:5432/payment_dev` |
| `production` (Docker) | `payment` | `jdbc:postgresql://postgres:5432/payment` |

Compose creates the `payment` database from `POSTGRES_DB` and the `payment_dev` database from
`src/main/resources/db/init-dev-database.sql` (only on first initialization). The user is
`payment` / `payment`.

The PostgreSQL data directory is **bind-mounted from the host** at `./data/postgres`, so the
database files are ordinary files on the host and survive `docker compose down`. Set
`POSTGRES_DATA_DIR=/absolute/path` to use another directory. The directory is ignored by git and
by the Docker build context. The PostgreSQL entrypoint fixes its ownership on first start; while
the container runs, the files are owned by the container's `postgres` user (uid 70), so inspect
them with `docker compose exec postgres ...` or `sudo` rather than editing them in place.
Port `5432` is published so the dev profile can connect from the host.

Tests use an in-memory H2 database so they do not need PostgreSQL.

## Docker (production only)

The Dockerfile pins the Spring profile at startup:

```text
java -Dspring.profiles.active=production -jar /app/app.jar
```

So the container always uses `application-production.properties`: PostgreSQL at
`postgres:5432/payment`, port `9090`, listening on `0.0.0.0`.

Use the deployment script to build the current working tree and publish it to Docker:

```bash
./deploy.sh
```

It runs `docker compose build` for the gateway, starts/updates the whole stack, waits for the
gateway to answer, and prints the URLs. Other commands:

```bash
./deploy.sh logs      # follow the gateway logs
./deploy.sh status    # show the Compose stack status
./deploy.sh restart   # recreate the gateway from the current image
./deploy.sh down      # remove containers and network, keep ./data/postgres
```

`docker compose up -d --build` still works if you prefer raw Compose.

The app is published on `http://<host>:9090`. Compose also starts the bank simulator and sets
`BANK_URL=http://bank_simulator:8080/payments`; the property default remains
`http://localhost:8080/payments`, the same host used in dev. The gateway waits for PostgreSQL to
pass its health check before starting.

The schema is initialized from `src/main/resources/db/schema.sql` on every start with
`CREATE TABLE IF NOT EXISTS`. Use a migration tool such as Flyway or Liquibase for later schema
changes.

This version adds the idempotency and encrypted card-number columns and the outbox table. Before the first updated
startup, manually remove the old tables in each existing database (this deletes existing payment
data; do not run it if that data must be retained):

```bash
docker compose exec postgres psql -U payment -d payment \
  -c "DROP TABLE IF EXISTS payment_outbox; DROP TABLE IF EXISTS payments;"
docker compose exec postgres psql -U payment -d payment_dev \
  -c "DROP TABLE IF EXISTS payment_outbox; DROP TABLE IF EXISTS payments;"
```

PostgreSQL and H2 both support the transactions used to insert the payment/outbox pair atomically.
The outbox stores the card number and CVV as separate encrypted values and clears them after a
successful authorization response; the payment table retains only its encrypted card-number copy.
The production profile requires `PAYMENT_OUTBOX_ENCRYPTION_KEY`, a stable Base64-encoded 32-byte
AES key. Keep it in a secret store or a git-ignored `.env`; do not rotate it while encrypted tasks
remain pending. The dev profile has a local-only fallback key.
