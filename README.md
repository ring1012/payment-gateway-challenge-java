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

## Payment lifecycle and stored state

Every accepted `POST /payment` writes two rows in a single database transaction: the payment and an
encrypted outbox task. The payment row never stores the card number in plaintext; the outbox holds
the encrypted card number, encrypted CVV, and the bank request fields until authorization finishes.

`payments.status` is `INIT`, `AUTHORIZED`, `DECLINED`, or `REJECTED`.
`payment_outbox.status` is `PENDING`, `PROCESSING`, or `COMPLETED`.
Defaults: 30-second lease, 5-second initial retry delay capped at 5 minutes, and a worker that
starts polling one minute after startup, then polls every minute with 0-15 seconds of random jitter.

### Rows written for an accepted payment

| Table | Column | Value in insert transaction T1 | Value after completion transaction T2 |
| --- | --- | --- | --- |
| `payments` | `id` | generated UUID `P` | unchanged |
| `payments` | `status` | `INIT` | `AUTHORIZED` or `DECLINED` |
| `payments` | `card_number_last_four` | last 4 digits | unchanged |
| `payments` | `expiry_month`, `expiry_year`, `currency`, `amount` | from the request | unchanged |
| `payments` | `idempotency_key` | unique `Idempotency-Key` value | unchanged |
| `payments` | `encrypted_card_number` | AES-GCM encrypted PAN | retained |
| `payment_outbox` | `payment_id` | `P` (FK to `payments.id`) | unchanged |
| `payment_outbox` | `encrypted_card_number`, `encrypted_cvv` | separately AES-GCM encrypted PAN and CVV | cleared to `''` |
| `payment_outbox` | `expiry_date`, `currency`, `amount` | bank request fields | unchanged |
| `payment_outbox` | `status` | `PENDING` | `COMPLETED` |
| `payment_outbox` | `attempts` | `0` | number of claims |
| `payment_outbox` | `available_at` | now | unchanged after completion |
| `payment_outbox` | `lease_until`, `lease_token` | `NULL` | `NULL` |
| `payment_outbox` | `created_at`, `updated_at` | now | `updated_at` set by each state change |

Invalid requests other than a card-number format failure write nothing. When only the card-number
format is invalid, the gateway writes a single `payments` row with `REJECTED`, no
`encrypted_card_number`, and no outbox row.

### Case 1 - bank reachable: authorization completes inside the POST

```mermaid
sequenceDiagram
    autonumber
    participant M as Merchant
    participant G as Gateway
    participant DB as PostgreSQL
    participant B as Bank simulator

    M->>G: POST /payment with Idempotency-Key K
    Note over G,DB: T1 - both inserts in one transaction
    G->>DB: INSERT payments P (status=INIT, last4=4242, encrypted_card_number)
    G->>DB: INSERT payment_outbox (status=PENDING, attempts=0, lease_until=NULL)
    G->>DB: CAS claim P (status=PROCESSING, lease_token=L1, lease_until=now+30s, attempts=1)
    DB-->>G: 1 row claimed
    G->>B: POST /payments with decrypted card data
    B-->>G: authorized true or false
    Note over G,DB: T2 - outbox and payment updated in one transaction
    G->>DB: UPDATE payment_outbox SET status=COMPLETED, encrypted values cleared, lease cleared WHERE lease_token=L1
    G->>DB: UPDATE payments SET status=AUTHORIZED or DECLINED WHERE id=P AND status=INIT
    G-->>M: 201 Created with status Authorized or Declined
```

### Case 2 - bank unavailable or process lost: INIT stays until a later poll

```mermaid
sequenceDiagram
    autonumber
    participant M as Merchant
    participant G as Gateway
    participant DB as PostgreSQL
    participant B as Bank simulator
    participant W as Scheduled worker

    M->>G: POST /payment (optionally X-Mock-Outbox-Delay: true)
    Note over G,DB: T1 - payments INIT and payment_outbox PENDING commit atomically
    alt immediate call attempted
        G->>DB: CAS claim P (status=PROCESSING, lease_token=L1, lease_until=now+30s, attempts=1)
        G->>B: POST /payments
        B-->>G: timeout or non-2xx
        G->>DB: reschedule WHERE lease_token=L1 (status=PENDING, available_at=now+5s)
        Note over DB: payments.status stays INIT and attempts stays 1
    else delay header set or process died after T1
        Note over DB: outbox stays PENDING (due now) or PROCESSING with a lease
    end
    G-->>M: 201 Created with status Init, or no response if the process died
    opt merchant retries the same request
        M->>G: POST /payment with the same Idempotency-Key K
        G->>DB: SELECT payments by idempotency_key
        G-->>M: existing payment returned, no second outbox row
    end
    Note over W: first poll 60s after startup, then every 60s plus 0-15s jitter
    W->>DB: findClaimable (PENDING due OR PROCESSING with lease_until at or before now)
    W->>DB: CAS claim P (status=PROCESSING, new lease_token, attempts=attempts+1)
    alt bank available now
        W->>DB: T2 complete (outbox COMPLETED with secrets cleared, payments AUTHORIZED or DECLINED)
    else still unavailable
        W->>DB: reschedule (status=PENDING, available_at=now+min(300s, 5s*2^attempts))
    end
```

### Case 3 - lease expires while the bank hangs: workers compete, one completion wins

```mermaid
sequenceDiagram
    autonumber
    participant A as Worker A
    participant DB as PostgreSQL
    participant B as Bank simulator
    participant W as Worker B

    A->>DB: CAS claim P (status=PROCESSING, lease_token=L1, lease_until=T+30s, attempts=n)
    A->>B: POST /payments (bank hangs)
    Note over DB: lease_until passes while A is still waiting for the bank
    W->>DB: poll sees PROCESSING with lease_until at or before now
    W->>DB: CAS claim P (lease_token=L2, lease_until=now+30s, attempts=n+1)
    DB-->>W: 1 row claimed, A no longer owns the task
    par at-least-once bank delivery
        A->>B: POST /payments
        W->>B: POST /payments
    end
    B-->>A: response
    B-->>W: response
    A->>DB: complete WHERE lease_token=L1
    DB-->>A: 0 rows, stale result discarded
    alt bank available
        W->>DB: T2 complete WHERE lease_token=L2
        Note over DB: outbox COMPLETED with secrets cleared, payments AUTHORIZED or DECLINED
    else bank still unavailable
        W->>DB: reschedule WHERE lease_token=L2 (status=PENDING, backoff up to 300s)
        Note over DB: the next poll repeats the same claim and lease cycle
    end
```

### State machines

```mermaid
stateDiagram-v2
    [*] --> INIT: valid request with outbox
    INIT --> AUTHORIZED: bank authorized
    INIT --> DECLINED: bank declined
    [*] --> REJECTED: invalid card format only
    note right of REJECTED: no outbox row and no encrypted card number
```

```mermaid
stateDiagram-v2
    [*] --> PENDING: inserted with the payment
    PENDING --> PROCESSING: CAS claim, attempts incremented
    PROCESSING --> PENDING: bank failure, lease cleared, backoff set
    PROCESSING --> PROCESSING: lease expired, another worker claims
    PROCESSING --> COMPLETED: completion updates payment and clears secrets
```

Because the bank call is not part of the database transaction, a process can die after the bank
accepted the request but before completion commits. The lease then expires and another worker
reclaims the task, so the bank may receive the same authorization request more than once. Any
late complete or reschedule from the previous owner matches zero rows because its lease token no
longer matches; only the current lease owner can move the payment to its final status.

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
