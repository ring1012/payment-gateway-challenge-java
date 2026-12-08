# Code Design

## Structure

The code follows a small layered design:

- `controller` (`PaymentGatewayController`) - HTTP boundary; maps requests/responses, no business logic.
- `service` (`PaymentGatewayService`) - application/use-case logic: validation, orchestration, status mapping, persistence, metrics.
- `service` (`PaymentOutboxProcessor`) - claims durable authorization tasks; it authorizes immediately for normal POSTs and also runs as the scheduled retry worker.
- `service` (`OutboxPayloadCipher`) - AES-GCM encryption for sensitive bank request fields retained for crash recovery.
- `service` (`BankSimulatorClient`) - integration boundary to the acquiring bank; translates transport failures.
- `repository`/`mapper` (`PaymentsRepository`, `PaymentEntity`, `PaymentEntityMapper` (MapStruct), `PaymentsMapper`, MyBatis XML) - persistence boundary; the generated API model never reaches the database layer.
- `repository`/`mapper` (`OutboxRepository`, `OutboxTask`, `OutboxMapper`, MyBatis XML) - persistence boundary for task leases and completion.
- `model` / `bank.model` - generated API models from OpenAPI contracts (merchant and bank kept separate).
- `exception` - typed failures thrown by the service; the controller translates them to consistent API errors.
- `configuration` - infrastructure beans (RestTemplate timeouts, OpenAPI resource exposure).

## Key design choices

- **Contract-first DTOs**: models are generated from OpenAPI to prevent drift between code and documentation.
- **Separation of contracts**: merchant API and bank simulator models live in different packages/specs because they evolve independently.
- **Explicit validation**: format checks come from annotations/schema; domain rules (expiry not in past, ISO 4217 currency) live in the service where they are testable.
- **Currency metadata**: `CurrencySupport` wraps the ISO 4217 `CurrencyCode` enum from `nv-i18n`, which supplies the numeric code and the currency-specific minor unit used to read amounts.
- **Sensitive persistence**: only the last 4 card digits are returned; the full card number is persisted encrypted in `payments`, and the full card number and CVV are persisted encrypted in separate outbox fields until completion.
- **Idempotency**: `Idempotency-Key` is stored under a unique constraint. Concurrent duplicate inserts are resolved by returning the already-created payment after the losing transaction rolls back.
- **Transactional outbox**: inserting the `INIT` payment and its `PENDING` outbox row happens in one Spring transaction. For a normal POST, the service immediately claims that task, calls the bank, then completes the payment and outbox in one transaction. The database must support transactions (PostgreSQL in dev/production; H2 in tests).
- **State machine**: payment state is `INIT -> AUTHORIZED | DECLINED`, or `REJECTED` for a malformed card number when the remaining request is valid. Outbox state is `PENDING -> PROCESSING -> COMPLETED`. Bank failures return the task to `PENDING` with capped exponential backoff (5 seconds to 5 minutes by default).
- **Leases and compare-and-set**: the worker reads candidate IDs, then atomically claims each task only if it is pending and due or its prior processing lease expired. The successful claimant immediately processes the candidate; a UUID lease token fences off stale workers. If the process dies after claiming, the next worker can reclaim it after 30 seconds.
- **At-least-once delivery**: a process can die after the bank accepted a request but before the completion transaction commits. The task will be retried after lease expiry, so the bank may see the same authorization request more than once; the simulator contract does not provide a downstream idempotency guarantee.
- **Sensitive payloads**: the payment table stores the full card number encrypted; the outbox stores separately AES-GCM-encrypted card number and CVV fields plus the non-sensitive bank request fields. Full card number and CVV are never stored in plaintext or logs. Completed outbox secret fields are cleared. Production must keep `PAYMENT_OUTBOX_ENCRYPTION_KEY` stable while pending tasks exist.
- **Polling cadence**: scheduled processing begins one minute after startup and then runs every minute. Each poll waits a random 0–15 seconds before querying to spread concurrent CAS attempts across pods. The console's `X-Mock-Outbox-Delay: true` header skips the immediate bank call and leaves the task for the scheduled worker to authorize on a later poll.
- **Atomic completion**: after the bank responds, one database transaction marks the outbox task `COMPLETED`, clears its encrypted card/CVV values, and updates the payment to `AUTHORIZED` or `DECLINED`; a failed update rolls both tables back.
- **Bank failures**: transport errors are logged and rescheduled; POST stays `201 Init` instead of failing because the payment and task are already durable, and the scheduled worker retries later.
- **Rejected card submissions**: when card-number format is the only validation failure, the gateway stores a payment with `REJECTED`, no encrypted PAN, and no outbox task. The `400` response includes its ID and status; other invalid requests remain unpersisted.
- **Small, testable units**: service logic is unit-tested with mocked repository/client; controller is tested with MockMvc; OpenAPI spec is tested for required rules.

## Trade-offs / future improvements

- **Persistence model**: DB stores status/amount/currency/expiry/last4, idempotency key, and encrypted PAN for accepted payments. Rejected card-format submissions store no PAN. Production would add timestamps, merchant id, auth code reference, audit trail, and masking/tokenization strategy.
- **Currency/amount**: integer minor units are good; the ISO 4217 minor unit defines the decimal places, while maximums and acquirer limits remain out of scope.
- **Resilience**: the worker uses delayed retries and leases; alerting on long-lived `INIT` rows and downstream duplicate authorization risk remains an operational consideration.
- **Security**: authn/authz for merchants, TLS, secret management, PCI-scoped handling, request size limits, rate limiting.
- **Observability**: metrics are added; next steps are tracing (OpenTelemetry), correlation IDs, structured JSON logs.
