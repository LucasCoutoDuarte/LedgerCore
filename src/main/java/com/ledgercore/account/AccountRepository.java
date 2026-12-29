package com.ledgercore.account;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface AccountRepository extends JpaRepository<Account, UUID> {

    /**
     * Trava as contas sempre em ordem ascendente de id: o PostgreSQL aplica o FOR UPDATE linha a linha
     * depois do ORDER BY, então duas transações nunca esperam uma pela outra em ciclo.
     *
     * <p>SQL nativo porque o PESSIMISTIC_WRITE do Hibernate gera FOR NO KEY UPDATE no PostgreSQL.
     */
    @Query(value = "SELECT * FROM accounts WHERE id IN (:ids) ORDER BY id FOR UPDATE", nativeQuery = true)
    List<Account> lockAllInIdOrder(Collection<UUID> ids);

    /** Só o id: carregar a entidade antes do lock deixaria um saldo defasado no contexto de persistência. */
    @Query("select a.id from Account a where a.accountType = com.ledgercore.account.AccountType.CLEARING "
            + "and a.currency = :currency")
    Optional<UUID> findClearingAccountId(String currency);
}
