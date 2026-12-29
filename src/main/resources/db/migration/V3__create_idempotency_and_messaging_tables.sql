CREATE TABLE idempotency_keys (
    idempotency_key VARCHAR(100) PRIMARY KEY,
    request_hash    VARCHAR(64)  NOT NULL,
    response_status INTEGER      NOT NULL,
    -- TEXT, e não JSONB: JSONB reordena chaves e a resposta repetida deve ser idêntica à original.
    response_body   TEXT         NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL
);

CREATE TABLE outbox_events (
    id             UUID        PRIMARY KEY,
    transaction_id UUID        NOT NULL REFERENCES transactions (id),
    event_type     VARCHAR(50) NOT NULL,
    payload        TEXT        NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL,
    published_at   TIMESTAMPTZ
);

CREATE INDEX ix_outbox_events_pending ON outbox_events (created_at, id) WHERE published_at IS NULL;

CREATE TABLE processed_events (
    event_id     UUID        PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE statement_dispatches (
    id             UUID          PRIMARY KEY,
    event_id       UUID          NOT NULL REFERENCES processed_events (event_id),
    account_id     UUID          NOT NULL REFERENCES accounts (id),
    transaction_id UUID          NOT NULL REFERENCES transactions (id),
    event_type     VARCHAR(50)   NOT NULL,
    entry_type     VARCHAR(10)   NOT NULL CHECK (entry_type IN ('DEBIT', 'CREDIT')),
    amount         NUMERIC(19,4) NOT NULL,
    currency       VARCHAR(3)    NOT NULL,
    balance_after  NUMERIC(19,4) NOT NULL,
    created_at     TIMESTAMPTZ   NOT NULL,
    CONSTRAINT uq_statement_dispatches_event_account UNIQUE (event_id, account_id)
);
