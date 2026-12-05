# Instructions for candidates

This is the Java version of the Payment Gateway challenge. If you haven't already read this [README.md](https://github.com/cko-recruitment/) on the details of this exercise, please do so now.

## Requirements
- JDK 17
- Docker

## Template structure

src/ - A skeleton SpringBoot Application

test/ - Some simple JUnit tests

imposters/ - contains the bank simulator configuration. Don't change this

.editorconfig - don't change this. It ensures a consistent set of rules for submissions when reformatting code

docker-compose.yml - configures the bank simulator


## API Documentation
The API contract is defined in `src/main/resources/openapi/payment-gateway.yaml`. That file is the
only source of truth for paths, request/response schemas, validation rules and examples.

It is kept under `openapi/` rather than `static/` because it exists to generate models and
documentation, not to serve general web assets. `ApplicationConfiguration` exposes that folder under
`/openapi/**`, which is what Swagger UI loads.

The merchant API models (`PostPaymentRequest`, `PostPaymentResponse`, `ErrorResponse`,
`PaymentStatus`) are generated from that file by the OpenAPI Generator Gradle plugin into
`build/generated/openapi` and added to the main source set.

The bank simulator contract is kept separately in
`src/main/resources/openapi/bank-simulator.yaml`. Its models (`BankPaymentRequest`,
`BankPaymentResponse`, `BankErrorResponse`) are generated into
`com.checkout.payment.gateway.bank.model` under `build/generated/openapi-bank`. They are not
hand-written POJOs.

`compileJava` depends on both generator tasks, so a normal build regenerates everything:

```bash
./gradlew openApiGenerate       # merchant API models
./gradlew openApiGenerateBank   # bank simulator models
./gradlew test                  # generation + compilation + tests
```

Do not edit the generated classes by hand; change the corresponding YAML and rebuild.

Swagger UI is configured to load that file directly and is available at:
**http://localhost:8090/swagger-ui/index.html**

The raw contract is served at **http://localhost:8090/openapi/payment-gateway.yaml**.

**Feel free to change the structure of the solution, use a different library etc.**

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

The PostgreSQL data directory is backed by the named volume `postgres-data`, so data survives
container recreation. Port `5432` is published so the dev profile can connect from the host.

Tests use an in-memory H2 database so they do not need PostgreSQL.

## Docker (production only)

The Dockerfile pins the Spring profile at startup:

```text
java -Dspring.profiles.active=production -jar /app/app.jar
```

So the container always uses `application-production.properties`: PostgreSQL at
`postgres:5432/payment`, port `9090`, listening on `0.0.0.0`.

```bash
docker compose up -d --build
```

The app is published on `http://<host>:9090`. Compose also starts the bank simulator and sets
`BANK_URL=http://bank_simulator:8080/payments`; the property default remains
`http://localhost:8080/payments`, the same host used in dev. The gateway waits for PostgreSQL to
pass its health check before starting.

Useful commands:

```bash
docker compose logs -f payment-gateway
docker compose down
docker compose down -v   # also delete the PostgreSQL volume
```

The schema is initialized from `src/main/resources/db/schema.sql` on every start with
`CREATE TABLE IF NOT EXISTS`. Use a migration tool such as Flyway or Liquibase for later schema
changes.
