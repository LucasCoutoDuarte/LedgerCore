package com.ledgercore.ledger;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface LedgerTransactionRepository extends JpaRepository<LedgerTransaction, UUID> {

    @Query(value = "SELECT * FROM transactions WHERE id = :id FOR UPDATE", nativeQuery = true)
    Optional<LedgerTransaction> lockById(UUID id);
}
