# Testing Strategy

## How to run

```bash
cd payment-gateway-challenge-java
./gradlew test
```

`./gradlew test` also regenerates OpenAPI models (tasks `openApiGenerate` / `openApiGenerateBank` depend on compile).

## Current test layers

| Test | Type | What it covers |
|---|---|---|
| `PaymentGatewayServiceTest` | Unit (JUnit + Mockito) | Business rules (expiry/currency), synchronous authorization for normal requests, `INIT` for the demo delay, duplicate-key behavior, repository interaction, metrics outcome counter |
| `PaymentOutboxProcessorTest` | Unit (JUnit + Mockito) | Immediate authorization, lease compare-and-set, authorization completion, delayed retry on bank failure, no bank call when another worker owns the task |
| `OutboxPayloadCipherTest` | Unit (JUnit) | AES-GCM encryption independently protects card number and CVV and permits recovery |
| `CurrencySupportTest` | Unit (JUnit) | ISO 4217 resolution, non-payable entries, currency-specific minor units |
| `PaymentGatewayControllerTest` | Web slice/integration (`@SpringBootTest` + MockMvc, test profile) | HTTP contract: 201/200/400/404 paths, required idempotency key, duplicate submits create one payment/outbox task, synchronous `Authorized`/`Declined`, delayed `INIT` to `Authorized`, retry state when bank is unavailable, no bank call on invalid request |
| Rejected-card and delayed-outbox cases | Controller integration | Invalid card alone returns 400 with a persisted `Rejected` ID and no outbox; mock header defers bank authorization to worker processing |
| `BankSimulatorClientTest` | Unit/integration around client boundary | Bank request mapping, timeout/empty response/unavailable handling (RestTemplate stubbed/mocked as appropriate) |
| `OpenApiSpecificationTest` | Contract/spec test | OpenAPI file contains required endpoints, request constraints, enums, and documented responses |

## Testing principles used

- **Test behavior, not implementation details**: service tests assert returned status and side effects (store called / not called).
- **Negative and edge cases**: expired card, unsupported currency, malformed amount, invalid/missing idempotency key, invalid UUID, missing payment, bank timeout/unavailable.
- **Security-sensitive assertions**: response does not contain `cardNumber`/`cvv`.
- **Contract confidence**: OpenAPI spec is checked in tests; generated models keep code aligned with spec.
- **Fast feedback**: tests use H2 in-memory DB (`application-test.properties`), no external Postgres/bank required.

## Gaps / next tests (if extending)

- Controller/service tests for every validation rule in the spec (card length/pattern, cvv pattern, expiry month bounds, missing fields).
- Repository/MyBatis mapper integration test against real PostgreSQL (Testcontainers) to catch SQL/mapping issues not visible with H2.
- Bank client tests for specific HTTP error payloads/status codes from the simulator contract.
- Concurrent database duplicate-key contention against PostgreSQL.
- Worker crash-after-bank-success integration testing; the expected delivery model is at-least-once.
- Contract tests against a running service (e.g. Spring Cloud Contract / Pact) for consumer confidence.
- Observability tests: assert `/actuator/health` and `/actuator/prometheus` expose expected metrics.
- Non-functional: load test for latency/throughput, timeout behavior, and DB pool saturation.
