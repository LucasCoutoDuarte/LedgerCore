-- ledger_entries é append-only: correções só por lançamento compensatório.
CREATE FUNCTION reject_ledger_entry_mutation() RETURNS trigger
    LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'ledger_entries is append-only: % is not allowed', TG_OP
        USING ERRCODE = 'restrict_violation';
END;
$$;

CREATE TRIGGER trg_ledger_entries_append_only
    BEFORE UPDATE OR DELETE ON ledger_entries
    FOR EACH ROW EXECUTE FUNCTION reject_ledger_entry_mutation();

-- TRUNCATE não dispara triggers de linha, então precisa do seu próprio bloqueio.
CREATE TRIGGER trg_ledger_entries_no_truncate
    BEFORE TRUNCATE ON ledger_entries
    FOR EACH STATEMENT EXECUTE FUNCTION reject_ledger_entry_mutation();

-- Validado no COMMIT (DEFERRED), quando todas as pernas da transação já foram inseridas.
CREATE FUNCTION assert_transaction_balanced() RETURNS trigger
    LANGUAGE plpgsql AS $$
DECLARE
    difference NUMERIC;
BEGIN
    SELECT SUM(CASE entry_type WHEN 'DEBIT' THEN amount ELSE -amount END)
      INTO difference
      FROM ledger_entries
     WHERE transaction_id = NEW.transaction_id;

    IF difference <> 0 THEN
        RAISE EXCEPTION 'transaction % is unbalanced by %', NEW.transaction_id, difference
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER trg_ledger_entries_balanced
    AFTER INSERT ON ledger_entries
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION assert_transaction_balanced();
