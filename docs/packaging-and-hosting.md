# Packaging & Hosting

## Build artifact

- Build tool: Gradle (`./gradlew clean bootJar`).
- Runtime: Java 17 (Spring Boot 3.1.x).
- Artifact: executable Spring Boot jar (`build/libs/*-SNAPSHOT.jar`).

## Docker packaging

`Dockerfile` uses a multi-stage build:

1. **Builder** (`eclipse-temurin:17-jdk`): copies Gradle wrapper/build files, warms dependencies, copies `src`, builds `bootJar`.
2. **Runtime** (`eclipse-temurin:17-jre`): copies only the jar, runs as non-root `app` user, exposes 8090/9090.

Runtime image starts with:

```text
java -Dspring.profiles.active=production -jar /app/app.jar
```

This pins containers to the `production` profile (no accidental dev config in Docker).

## Local/runtime composition

`docker-compose.yml` provides a runnable local stack:

- `payment-gateway` - the service (port `9090`).
- `postgres` - PostgreSQL 16 (port `127.0.0.1:5432`, health-checked). Data bind-mounted to `./data/postgres` for persistence.
- `bank_simulator` - Mountebank imposters (ports `2525`, `8080`).
- `prometheus` - scrapes gateway metrics (port `9191`).
- `grafana` - visualizes Prometheus metrics (port `3000`, provisioned datasource/dashboard).

The gateway depends on Postgres health and bank simulator startup; it receives `BANK_URL=http://bank_simulator:8080/payments` and a stable `PAYMENT_OUTBOX_ENCRYPTION_KEY`.

## Profiles / configuration

| Profile | Use | Port | DB |
|---|---|---|---|
| `dev` (default) | local run (`./gradlew bootRun`) | `8090` | `localhost:5432/payment_dev` |
| `production` | Docker/container | `9090` | `postgres:5432/payment` (overridable by env) |
| `test` | automated tests | n/a | H2 in-memory |

Production DB settings can be overridden with `DB_URL`, `DB_USER`, `DB_PASSWORD`; bank URL via `BANK_URL`. Supply `PAYMENT_OUTBOX_ENCRYPTION_KEY` as Base64-encoded 32-byte key material through the deployment secret manager. Keep the key stable until all queued payloads are complete.

## Deploy/run commands

```bash
# local stack
cd payment-gateway-challenge-java
./deploy.sh           # build + up + wait for readiness
./deploy.sh logs
./deploy.sh status
./deploy.sh down      # removes containers/network, keeps ./data/postgres

# or raw compose
docker compose up -d --build
```

## Hosting considerations (production)

- Run behind an ingress/LB with TLS; do not expose Postgres/bank simulator publicly.
- Externalize secrets (DB password, API keys) via secret manager / env injection.
- Use a managed Postgres or hardened StatefulSet with backups; replace `schema.sql` init with migrations (Flyway/Liquibase).
- Add horizontal scaling only with stateless app config; DB/pool sizing and bank dependency limits must be considered.
- Health checks: use `/actuator/health` (and probes) for container/orchestrator liveness/readiness.
- CI/CD: build + test + image scan + publish immutable image tag + deploy by digest/tag.
