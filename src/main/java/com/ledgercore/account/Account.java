package com.ledgercore.account;

import com.ledgercore.shared.ErrorCode;
import com.ledgercore.shared.LedgerException;
import com.ledgercore.shared.Money;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Conta sob a ótica do passivo da instituição: crédito aumenta o saldo e débito diminui.
 * Contas CLEARING são a contrapartida do dinheiro que entra e, por isso, podem ficar negativas.
 */
@Entity
@Table(name = "accounts")
public class Account {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 120)
    private String ownerName;

    @Column(nullable = false, length = 20)
    private String documentId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AccountType accountType;

    @Column(nullable = false, length = 3)
    private String currency;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal balance;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AccountStatus status;

    @Version
    private long version;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    protected Account() {
    }

    public Account(String ownerName, String documentId, AccountType accountType, String currency, Instant createdAt) {
        this.ownerName = ownerName;
        this.documentId = documentId;
        this.accountType = accountType;
        this.currency = currency;
        this.balance = Money.normalize(BigDecimal.ZERO);
        this.status = AccountStatus.ACTIVE;
        this.createdAt = createdAt;
    }

    public void debit(BigDecimal amount) {
        requirePositive(amount);
        BigDecimal newBalance = balance.subtract(amount);
        if (accountType == AccountType.CUSTOMER && newBalance.signum() < 0) {
            throw new LedgerException(ErrorCode.INSUFFICIENT_FUNDS, "Insufficient funds in account " + id);
        }
        balance = newBalance;
    }

    public void credit(BigDecimal amount) {
        requirePositive(amount);
        balance = balance.add(amount);
    }

    private static void requirePositive(BigDecimal amount) {
        if (amount.signum() <= 0) {
            throw new LedgerException(ErrorCode.INVALID_REQUEST, "Amount must be greater than zero");
        }
    }

    public UUID getId() {
        return id;
    }

    public String getOwnerName() {
        return ownerName;
    }

    public AccountType getAccountType() {
        return accountType;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getBalance() {
        return balance;
    }

    public AccountStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
