# Observability

This service uses Spring Boot Actuator + Micrometer for runtime observability.

## What is exposed

The application exposes these actuator endpoints (configured in `src/main/resources/application.properties`):

- `GET /actuator/health` - liveness/readiness-style health status (includes probe support).
- `GET /actuator/info` - application info.
- `GET /actuator/metrics` - Micrometer metrics index.
- `GET /actuator/prometheus` - Prometheus scrape endpoint.

The endpoints are reachable on the environment-specific hosts:

| Environment | Base URL | Metrics path |
|---|---|---|
| Local (Docker) | `http://localhost:9090` | `http://localhost:9090/actuator/prometheus` |
| Production | `https://xo-9090.air1.pp.ua` | `https://xo-9090.air1.pp.ua/actuator/prometheus` |

`management.endpoint.health.show-details=never` is set to avoid leaking internal details.

## Application metrics

All metrics include the common tag `application=payment-gateway`.

### API endpoint metrics (controller)

`PaymentApiMetricsFilter` records per-endpoint HTTP metrics for both APIs:

- `payment.api.requests` (counter): request count, recorded for all API responses including validation and parsing failures.
- `payment.api.request.duration` (timer): request latency, recorded for all API responses including validation and parsing failures.

Tags: `method` (`POST`/`GET`), `path` (`/payment`, `/payment/{id}`), `status` (`200/201/400/404/500`), `outcome` (`success`/`error`).

`payment.api.request.duration` is exported as a Prometheus histogram with SLO bucket boundaries of 50ms, 100ms, 250ms, 500ms, 1s, 2s, and 5s (configured in `application.properties`). The Grafana p95 panel therefore uses `histogram_quantile(... _bucket)`. Without this configuration Micrometer publishes a plain summary (`_count`/`_sum`/`_max`) and the panel has no data.

### Payment processing metrics (service)

`PaymentGatewayService` records domain-level metrics around payment processing:

- `payment.process.duration` (timer): time spent handling payment processing logic.
- `payment.process.outcome` (counter, tagged by `outcome`):
  - `init` - payment and outbox row were durably created
  - `authorized` - bank approved the payment
  - `declined` - bank declined the payment
  - `validation-error` - a non-card validation rule failed; no payment was stored
  - `rejected` - a malformed card number was recorded as a `REJECTED` payment (not sent to bank)
  - `bank-error` - an outbox attempt failed and was scheduled for retry

## Logs

The service uses SLF4J (`LoggerFactory`) with structured, contextual messages:

- Controller/service logs include payment id and status on successful processing.
- Validation failures are logged at debug level with the reason.
- Bank simulator connectivity/timeouts are logged as warnings and include the payment ID for retry investigation.
- Sensitive data is **not logged**: full card number and CVV are never written to logs or stored in plaintext; only last 4 digits are returned. The payment table retains an AES-GCM-encrypted card number, and the outbox stores encrypted card number and CVV in separate fields until completion.

Recommended production practice (next step): emit JSON logs (e.g. Logback encoder) and ship to a log aggregator (ELK/Loki) with correlation/request IDs.

## Running Prometheus + Grafana locally (Docker)

A minimal Prometheus + Grafana setup is included (separate containers, same Docker Compose stack/network).

1. Start the stack:

```bash
cd payment-gateway-challenge-java
docker compose up -d --build
```

2. Open:
- Gateway: http://localhost:9090
- Gateway metrics endpoint: http://localhost:9090/actuator/prometheus
- Prometheus UI: http://localhost:9191
- Grafana: http://localhost:3000 (default login `admin` / `admin`)

Prometheus is configured by `monitoring/prometheus.yml` to scrape `payment-gateway:9090/actuator/prometheus`.

Grafana is provisioned automatically from `monitoring/grafana/provisioning/` with:
- a Prometheus datasource (`http://prometheus:9090`)
- a "Payment Gateway" dashboard (`monitoring/grafana/dashboards/payment-gateway.json`) showing API request rate/total, p95 latency, payment outcomes, process/system CPU usage, and JVM heap usage.

The CPU and memory panels show metrics for the gateway JVM. Host-wide or per-container resource dashboards require a node or container exporter, which is not part of this Compose stack.

## Useful Prometheus queries

```promql
# API request rate by endpoint/status
sum(rate(payment_api_requests_total[5m])) by (method, path, status)

# API p95 latency by endpoint
histogram_quantile(0.95, sum(rate(payment_api_request_duration_seconds_bucket[5m])) by (le, method, path))

# Payment processing outcome rate (business result)
sum(rate(payment_process_outcome_total[5m])) by (outcome)

# JVM memory (example)
jvm_memory_used_bytes{application="payment-gateway"}
```

## Production notes / next steps

- Add tracing (OpenTelemetry + Micrometer Tracing) to propagate request/trace IDs across gateway -> bank.
- Secure actuator endpoints (separate management port, auth, or network policy); keep Prometheus scrape on an internal network.
- Add SLO-based alerts (error rate, bank timeout rate, latency p95/p99, DB health).
- Extend the Grafana dashboard (or add alert rules) for bank timeout rate, DB pool saturation, and SLO alerts.
