package com.ledgercore.ledger;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface LedgerEntryRepository extends JpaRepository<LedgerEntry, UUID> {

    List<LedgerEntry> findByTransactionId(UUID transactionId);

    @Query("""
            select new com.ledgercore.ledger.StatementResponse$Line(
                e.id, e.transactionId, t.type, e.entryType, e.amount, e.balanceAfter, e.createdAt)
            from LedgerEntry e join LedgerTransaction t on t.id = e.transactionId
            where e.accountId = :accountId and e.createdAt >= :from and e.createdAt < :until
            order by e.createdAt desc, e.id
            """)
    Page<StatementResponse.Line> findStatement(UUID accountId, Instant from, Instant until, Pageable pageable);
}
