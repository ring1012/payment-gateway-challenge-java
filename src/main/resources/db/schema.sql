CREATE TABLE IF NOT EXISTS payments (
    id                    CHAR(36)     NOT NULL,
    status                VARCHAR(20)  NOT NULL,
    card_number_last_four INT          NOT NULL,
    expiry_month          INT          NOT NULL,
    expiry_year           INT          NOT NULL,
    currency              VARCHAR(3)   NOT NULL,
    amount                INT          NOT NULL,
    PRIMARY KEY (id)
);
