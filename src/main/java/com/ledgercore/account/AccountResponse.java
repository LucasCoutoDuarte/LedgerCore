package com.ledgercore.account;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Não devolve o documento do titular: é dado pessoal e nenhum fluxo precisa dele na resposta. */
public record AccountResponse(UUID id, String ownerName, AccountType accountType, String currency,
                              BigDecimal balance, AccountStatus status, Instant createdAt) {

    static AccountResponse from(Account account) {
        return new AccountResponse(account.getId(), account.getOwnerName(), account.getAccountType(),
                account.getCurrency(), account.getBalance(), account.getStatus(), account.getCreatedAt());
    }
}
