# API Design

## Contract-first

- The merchant-facing contract is defined in `src/main/resources/openapi/payment-gateway.yaml`.
- The OpenAPI spec is the source of truth for paths, schemas, validation rules, examples, and error responses.
- Java request/response models are generated at build time (`./gradlew openApiGenerate`) into `build/generated/openapi` and are not hand-edited.
- The acquiring bank contract is kept separate in `src/main/resources/openapi/bank-simulator.yaml` and generated into `com.checkout.payment.gateway.bank.model`. This keeps external dependency models isolated from the merchant API.

## Endpoints

| Method | Path | Purpose | Success | Main errors |
|---|---|---|---|---|
| `POST` | `/payment` | Validate, store, authorize, and return a payment | `201 Created` | `400` invalid request |
| `GET` | `/payment/{id}` | Retrieve a stored payment | `200 OK` | `400` invalid UUID, `404` not found |

## Request/response decisions

- **Amount** is an integer in the currency's minor unit (`int32`) to avoid floating-point currency issues. The number of decimal places comes from ISO 4217: `100` = 1.00 GBP/USD/EUR, `100` = 100 JPY, `1000` = 1.000 KWD.
- **Currency** is a plain string validated at runtime as a payable ISO 4217 code using the `nv-i18n` `CurrencyCode` enum, so the supported set is not hard-coded in this project and invalid values still produce a clear `400`.
- **Card data**: request accepts `card_number` and `cvv` for authorization only; response never returns them. Only `cardNumberLastFour` is exposed.
- **Status** is an explicit enum: `Init`, `Authorized`, `Declined`, `Rejected`.
- **IDs** are UUIDs.
- **Idempotency** is required through the `Idempotency-Key` header (1–128 characters). The key is unique in the database; a repeat returns the original payment and does not create another outbox task.
- **Authorization**: a normal POST stores the payment and outbox task, immediately claims the task, calls the bank, and returns `Authorized` or `Declined`. The payment and outbox are updated in one transaction. When the bank is unavailable, POST returns `Init` and the scheduled worker retries.
- **Outbox processing**: the normal POST path uses the same claim/complete operations as the scheduled worker; polling starts one minute after application startup and repeats every minute, with up to 15 seconds of random delay before each query to reduce multi-pod CAS contention. Payment/outbox creation and final payment/outbox updates are transactional.
- **Console demo**: `X-Mock-Outbox-Delay: true` skips the immediate bank call and leaves the outbox task for the scheduled worker. POST returns `Init`; the regular worker later calls the bank.
- **Validation** is layered:
  - schema/bean validation for shape/format (OpenAPI-generated constraints, run by the controller's `Validator`)
  - business validation for rules not well expressed by schema (expiry in past, ISO 4217 currency)

## Error model

Errors return a consistent JSON body:

```json
{ "message": "..." }
```

Mapping (done in `PaymentGatewayController`, which returns the generated `ErrorResponse` directly):
- invalid card-number format with all other fields valid -> `400`, persisted payment with `Rejected`, and response `id`/`status`
- all other invalid body/field/path parameter cases -> `400`, with no payment or outbox row
- business validation failure -> `400`
- unknown payment id -> `404`
- unavailable bank -> the outbox task remains pending for delayed retry; the payment remains `Init`

The payment stores an AES-GCM-encrypted card number for authorized access and the outbox stores
separately encrypted card number and CVV until the task completes. The outbox secret fields are
cleared on completion; neither value is logged or returned.

Only a card-number format failure is recorded as a `Rejected` payment. The request remains a `400`
and its error response includes the persisted payment ID and status. Other validation failures
continue to return `400` with only an error message and are not persisted.

## Compatibility / evolution notes

- Additive fields can be added to responses without breaking clients.
- Breaking changes (renaming/removing fields, changing meaning/types) should be versioned (e.g. `/v1` or a new media type) and reflected in OpenAPI.
- The contract includes examples to support consumer understanding and contract testing.
