# Code Design

## Structure

The code follows a small layered design:

- `controller` (`PaymentGatewayController`) - HTTP boundary; maps requests/responses, no business logic.
- `service` (`PaymentGatewayService`) - application/use-case logic: validation, orchestration, status mapping, persistence, metrics.
- `service` (`BankSimulatorClient`) - integration boundary to the acquiring bank; maps request and translates transport failures.
- `repository`/`mapper` (`PaymentsRepository`, `PaymentEntity`, `PaymentEntityMapper` (MapStruct), `PaymentsMapper`, MyBatis XML) - persistence boundary; the generated API model never reaches the database layer.
- `model` / `bank.model` - generated API models from OpenAPI contracts (merchant and bank kept separate).
- `exception` - typed failures thrown by the service; the controller translates them to consistent API errors.
- `configuration` - infrastructure beans (RestTemplate timeouts, OpenAPI resource exposure).

## Key design choices

- **Contract-first DTOs**: models are generated from OpenAPI to prevent drift between code and documentation.
- **Separation of contracts**: merchant API and bank simulator models live in different packages/specs because they evolve independently.
- **Explicit validation**: format checks come from annotations/schema; domain rules (expiry not in past, ISO 4217 currency) live in the service where they are testable.
- **Currency metadata**: `CurrencySupport` wraps the ISO 4217 `CurrencyCode` enum from `nv-i18n`, which supplies the numeric code and the currency-specific minor unit used to read amounts.
- **No sensitive persistence**: only the last 4 card digits are stored/returned; full PAN and CVV are used transiently for bank authorization.
- **Failure mapping**: bank connectivity/timeout issues become `BankSimulatorException` -> `502`, keeping transport details out of the controller.
- **Small, testable units**: service logic is unit-tested with mocked repository/client; controller is tested with MockMvc; OpenAPI spec is tested for required rules.

## Trade-offs / future improvements

- **Idempotency**: currently every POST creates a new payment. A real gateway should accept an idempotency key to make retries safe.
- **Persistence model**: DB stores status/amount/currency/expiry/last4 only. Production would add timestamps, merchant id, auth code reference, audit trail, and masking/tokenization strategy.
- **Currency/amount**: integer minor units are good; the ISO 4217 minor unit defines the decimal places, while maximums and acquirer limits remain out of scope.
- **Resilience**: add bank call timeout tuning per endpoint, retries only where safe, circuit breaker/bulkhead (Resilience4j), and clearer timeout classification.
- **Security**: authn/authz for merchants, TLS, secret management, PCI-scoped handling, request size limits, rate limiting.
- **Observability**: metrics are added; next steps are tracing (OpenTelemetry), correlation IDs, structured JSON logs.
