CREATE TABLE IF NOT EXISTS payments (
    id                    CHAR(36)      NOT NULL,
    status                VARCHAR(20)   NOT NULL,
    card_number_last_four INT           NOT NULL,
    expiry_month          INT           NOT NULL,
    expiry_year           INT           NOT NULL,
    currency              VARCHAR(3)    NOT NULL,
    amount                INT           NOT NULL,
    idempotency_key       VARCHAR(128)  NOT NULL,
    encrypted_card_number VARCHAR(256)  NULL,
    PRIMARY KEY (id),
    CONSTRAINT uq_payments_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT ck_payments_status CHECK (status IN ('INIT', 'AUTHORIZED', 'DECLINED', 'REJECTED'))
);

CREATE TABLE IF NOT EXISTS payment_outbox (
    payment_id       CHAR(36)      NOT NULL,
    encrypted_card_number VARCHAR(256) NOT NULL,
    encrypted_cvv     VARCHAR(128) NOT NULL,
    expiry_date       VARCHAR(7)   NOT NULL,
    currency          VARCHAR(3)   NOT NULL,
    amount            INT          NOT NULL,
    status           VARCHAR(16)   NOT NULL,
    attempts         INT           NOT NULL DEFAULT 0,
    available_at     TIMESTAMP     NOT NULL,
    lease_until      TIMESTAMP     NULL,
    lease_token      CHAR(36)      NULL,
    created_at       TIMESTAMP     NOT NULL,
    updated_at       TIMESTAMP     NOT NULL,
    PRIMARY KEY (payment_id),
    CONSTRAINT fk_payment_outbox_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    CONSTRAINT ck_payment_outbox_status CHECK (status IN ('PENDING', 'PROCESSING', 'COMPLETED')),
    CONSTRAINT ck_payment_outbox_lease CHECK (
        (status = 'PROCESSING' AND lease_until IS NOT NULL AND lease_token IS NOT NULL)
        OR (status <> 'PROCESSING' AND lease_until IS NULL AND lease_token IS NULL)
    )
);

CREATE INDEX IF NOT EXISTS ix_payment_outbox_poll
    ON payment_outbox (status, available_at, lease_until);
