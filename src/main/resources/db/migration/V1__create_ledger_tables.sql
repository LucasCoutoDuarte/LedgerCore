CREATE TABLE accounts (
    id           UUID          PRIMARY KEY,
    owner_name   VARCHAR(120)  NOT NULL,
    document_id  VARCHAR(20)   NOT NULL,
    account_type VARCHAR(20)   NOT NULL CHECK (account_type IN ('CUSTOMER', 'CLEARING')),
    currency     VARCHAR(3)    NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    balance      NUMERIC(19,4) NOT NULL DEFAULT 0,
    status       VARCHAR(20)   NOT NULL CHECK (status IN ('ACTIVE', 'BLOCKED')),
    version      BIGINT        NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ   NOT NULL,
    CONSTRAINT ck_accounts_non_negative_balance CHECK (account_type = 'CLEARING' OR balance >= 0)
);

-- Uma única conta de compensação por moeda: é a contrapartida dos depósitos.
CREATE UNIQUE INDEX uq_accounts_clearing_currency ON accounts (currency) WHERE account_type = 'CLEARING';

CREATE TABLE transactions (
    id                       UUID          PRIMARY KEY,
    idempotency_key          VARCHAR(100)  NOT NULL CONSTRAINT uq_transactions_idempotency_key UNIQUE,
    type                     VARCHAR(20)   NOT NULL CHECK (type IN ('DEPOSIT', 'TRANSFER', 'REVERSAL')),
    reference_transaction_id UUID          REFERENCES transactions (id),
    amount                   NUMERIC(19,4) NOT NULL CHECK (amount > 0),
    currency                 VARCHAR(3)    NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    status                   VARCHAR(20)   NOT NULL CHECK (status IN ('COMPLETED', 'REVERSED')),
    created_at               TIMESTAMPTZ   NOT NULL,
    CONSTRAINT ck_transactions_reversal_reference
        CHECK ((type = 'REVERSAL') = (reference_transaction_id IS NOT NULL)),
    -- Garantia final contra estorno duplicado (NULLs não colidem em UNIQUE).
    CONSTRAINT uq_transactions_reference UNIQUE (reference_transaction_id)
);

CREATE TABLE ledger_entries (
    id             UUID          PRIMARY KEY,
    transaction_id UUID          NOT NULL REFERENCES transactions (id),
    account_id     UUID          NOT NULL REFERENCES accounts (id),
    entry_type     VARCHAR(10)   NOT NULL CHECK (entry_type IN ('DEBIT', 'CREDIT')),
    amount         NUMERIC(19,4) NOT NULL CHECK (amount > 0),
    balance_after  NUMERIC(19,4) NOT NULL,
    created_at     TIMESTAMPTZ   NOT NULL
);

CREATE INDEX ix_ledger_entries_transaction ON ledger_entries (transaction_id);
CREATE INDEX ix_ledger_entries_account_created ON ledger_entries (account_id, created_at DESC, id);
