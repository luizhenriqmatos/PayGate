CREATE TABLE payments (
    id                  VARCHAR(64)    PRIMARY KEY,
    idempotency_key     VARCHAR(128)   NOT NULL,
    amount              NUMERIC(17, 2) NOT NULL CHECK (amount > 0),
    currency            VARCHAR(3)     NOT NULL,
    status              VARCHAR(20)    NOT NULL,
    request_fingerprint VARCHAR(64)    NOT NULL,
    authorization_code  VARCHAR(64),
    failure_reason      VARCHAR(120),
    trace_id            VARCHAR(64),
    created_at          TIMESTAMPTZ    NOT NULL,
    updated_at          TIMESTAMPTZ    NOT NULL,
    version             BIGINT         NOT NULL,
    CONSTRAINT uk_payments_idempotency_key UNIQUE (idempotency_key)
);

-- Used by the recovery job: "payments in status X not touched since T".
CREATE INDEX idx_payments_status_updated_at ON payments (status, updated_at);

-- Consumer-side idempotency: one row per Kafka event already handled.
CREATE TABLE processed_events (
    event_id     VARCHAR(64) PRIMARY KEY,
    payment_id   VARCHAR(64) NOT NULL,
    event_type   VARCHAR(40) NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_processed_events_payment_id ON processed_events (payment_id);
