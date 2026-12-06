# API Design

## Contract-first

- The merchant-facing contract is defined in `src/main/resources/openapi/payment-gateway.yaml`.
- The OpenAPI spec is the source of truth for paths, schemas, validation rules, examples, and error responses.
- Java request/response models are generated at build time (`./gradlew openApiGenerate`) into `build/generated/openapi` and are not hand-edited.
- The acquiring bank contract is kept separate in `src/main/resources/openapi/bank-simulator.yaml` and generated into `com.checkout.payment.gateway.bank.model`. This keeps external dependency models isolated from the merchant API.

## Endpoints

| Method | Path | Purpose | Success | Main errors |
|---|---|---|---|---|
| `POST` | `/payment` | Validate, authorize, store, and return a payment | `201 Created` | `400` invalid request, `502` bank unavailable/timeout |
| `GET` | `/payment/{id}` | Retrieve a stored payment | `200 OK` | `400` invalid UUID, `404` not found |

## Request/response decisions

- **Amount** is an integer in the currency's minor unit (`int32`) to avoid floating-point currency issues. The number of decimal places comes from ISO 4217: `100` = 1.00 GBP/USD/EUR, `100` = 100 JPY, `1000` = 1.000 KWD.
- **Currency** is a plain string validated at runtime as a payable ISO 4217 code using the `nv-i18n` `CurrencyCode` enum, so the supported set is not hard-coded in this project and invalid values still produce a clear `400`.
- **Card data**: request accepts `card_number` and `cvv` for authorization only; response never returns them. Only `cardNumberLastFour` is exposed.
- **Status** is an explicit enum: `Authorized`, `Declined`.
- **IDs** are UUIDs.
- **Validation** is layered:
  - schema/bean validation for shape/format (OpenAPI-generated constraints, run by the controller's `Validator`)
  - business validation for rules not well expressed by schema (expiry in past, ISO 4217 currency)

## Error model

Errors return a consistent JSON body:

```json
{ "message": "..." }
```

Mapping (done in `PaymentGatewayController`, which returns the `ErrorResponse` directly):
- invalid body/field/path parameter -> `400`
- business validation failure -> `400`
- unknown payment id -> `404`
- bank simulator unavailable/timeout/empty response -> `502`

## Compatibility / evolution notes

- Additive fields can be added to responses without breaking clients.
- Breaking changes (renaming/removing fields, changing meaning/types) should be versioned (e.g. `/v1` or a new media type) and reflected in OpenAPI.
- The contract includes examples to support consumer understanding and contract testing.
