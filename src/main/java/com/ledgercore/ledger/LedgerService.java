package com.ledgercore.ledger;

import com.ledgercore.account.Account;
import com.ledgercore.account.AccountRepository;
import com.ledgercore.account.AccountStatus;
import com.ledgercore.account.AccountType;
import com.ledgercore.outbox.LedgerEvent;
import com.ledgercore.outbox.OutboxWriter;
import com.ledgercore.shared.ErrorCode;
import com.ledgercore.shared.LedgerException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Único ponto do sistema que altera saldos. MANDATORY: a movimentação precisa da transação aberta pela
 * camada de idempotência, para que lançamentos, saldos, evento e registro da chave confirmem juntos.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
public class LedgerService {

    private final AccountRepository accounts;
    private final LedgerTransactionRepository transactions;
    private final LedgerEntryRepository entries;
    private final OutboxWriter outbox;

    LedgerService(AccountRepository accounts, LedgerTransactionRepository transactions,
            LedgerEntryRepository entries, OutboxWriter outbox) {
        this.accounts = accounts;
        this.transactions = transactions;
        this.entries = entries;
        this.outbox = outbox;
    }

    public TransactionResponse deposit(String idempotencyKey, DepositRequest request) {
        UUID clearingId = accounts.findClearingAccountId(request.currency())
                .orElseThrow(() -> new LedgerException(ErrorCode.CURRENCY_MISMATCH,
                        "Deposits are not supported in " + request.currency()));
        AccountPair pair = lockAccounts(clearingId, request.accountId());
        requireCustomer(pair.credited());
        return post(idempotencyKey, TransactionType.DEPOSIT, null, pair, request.amount(), request.currency());
    }

    public TransactionResponse transfer(String idempotencyKey, TransferRequest request) {
        AccountPair pair = lockAccounts(request.sourceAccountId(), request.targetAccountId());
        requireCustomer(pair.debited());
        requireCustomer(pair.credited());
        return post(idempotencyKey, TransactionType.TRANSFER, null, pair, request.amount(), request.currency());
    }

    public TransactionResponse reverse(String idempotencyKey, UUID transactionId) {
        Map<EntryType, UUID> accountByEntry = entries.findByTransactionId(transactionId).stream()
                .collect(Collectors.toMap(LedgerEntry::getEntryType, LedgerEntry::getAccountId));
        if (accountByEntry.isEmpty()) {
            throw new LedgerException(ErrorCode.TRANSACTION_NOT_FOUND, "Transaction not found: " + transactionId);
        }
        // Pernas invertidas: quem recebeu devolve. Contas primeiro e transação depois, sempre nesta ordem.
        AccountPair pair = lockAccounts(accountByEntry.get(EntryType.CREDIT), accountByEntry.get(EntryType.DEBIT));
        LedgerTransaction original = transactions.lockById(transactionId).orElseThrow();
        if (original.getType() == TransactionType.REVERSAL) {
            throw new LedgerException(ErrorCode.NOT_REVERSIBLE, "A reversal cannot be reversed");
        }
        if (original.getStatus() == TransactionStatus.REVERSED) {
            throw new LedgerException(ErrorCode.ALREADY_REVERSED, "Transaction already reversed: " + transactionId);
        }
        original.markReversed();
        return post(idempotencyKey, TransactionType.REVERSAL, transactionId, pair, original.getAmount(),
                original.getCurrency());
    }

    private AccountPair lockAccounts(UUID debitedId, UUID creditedId) {
        if (debitedId.equals(creditedId)) {
            throw new LedgerException(ErrorCode.SAME_ACCOUNT, "Source and target accounts must be different");
        }
        Map<UUID, Account> locked = accounts.lockAllInIdOrder(List.of(debitedId, creditedId)).stream()
                .collect(Collectors.toMap(Account::getId, Function.identity()));
        return new AccountPair(require(locked, debitedId), require(locked, creditedId));
    }

    private TransactionResponse post(String idempotencyKey, TransactionType type, UUID referenceId,
            AccountPair pair, BigDecimal amount, String currency) {
        Account debited = pair.debited();
        Account credited = pair.credited();
        requireUsable(debited, currency);
        requireUsable(credited, currency);

        debited.debit(amount);
        credited.credit(amount);

        // Horário lido depois do lock: preserva a ordem dos lançamentos de uma mesma conta.
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        LedgerTransaction transaction = transactions.save(
                new LedgerTransaction(idempotencyKey, type, referenceId, amount, currency, now));
        UUID transactionId = transaction.getId();
        entries.saveAll(List.of(
                new LedgerEntry(transactionId, debited.getId(), EntryType.DEBIT, amount, debited.getBalance(), now),
                new LedgerEntry(transactionId, credited.getId(), EntryType.CREDIT, amount, credited.getBalance(),
                        now)));
        outbox.append(toEvent(transaction, pair));

        return new TransactionResponse(transactionId, type, transaction.getStatus(), referenceId, debited.getId(),
                credited.getId(), amount, currency, now);
    }

    private static LedgerEvent toEvent(LedgerTransaction transaction, AccountPair pair) {
        // A conta CLEARING é interna e não tem titular para receber extrato.
        List<LedgerEvent.Movement> movements = Stream.of(
                        movement(pair.debited(), EntryType.DEBIT), movement(pair.credited(), EntryType.CREDIT))
                .flatMap(stream -> stream)
                .toList();
        UUID eventId = UUID.randomUUID();
        UUID transactionId = transaction.getId();
        BigDecimal amount = transaction.getAmount();
        String currency = transaction.getCurrency();
        Instant at = transaction.getCreatedAt();
        return switch (transaction.getType()) {
            case DEPOSIT -> new LedgerEvent.DepositCompleted(eventId, transactionId, amount, currency, movements, at);
            case TRANSFER -> new LedgerEvent.TransferCompleted(eventId, transactionId, amount, currency, movements,
                    at);
            case REVERSAL -> new LedgerEvent.TransactionReversed(eventId, transactionId,
                    transaction.getReferenceTransactionId(), amount, currency, movements, at);
        };
    }

    private static Stream<LedgerEvent.Movement> movement(Account account, EntryType entryType) {
        return account.getAccountType() == AccountType.CUSTOMER
                ? Stream.of(new LedgerEvent.Movement(account.getId(), entryType, account.getBalance()))
                : Stream.empty();
    }

    private static Account require(Map<UUID, Account> locked, UUID id) {
        Account account = locked.get(id);
        if (account == null) {
            throw new LedgerException(ErrorCode.ACCOUNT_NOT_FOUND, "Account not found: " + id);
        }
        return account;
    }

    private static void requireCustomer(Account account) {
        if (account.getAccountType() != AccountType.CUSTOMER) {
            throw new LedgerException(ErrorCode.ACCOUNT_NOT_ELIGIBLE,
                    "Internal accounts cannot be used directly: " + account.getId());
        }
    }

    private static void requireUsable(Account account, String currency) {
        if (account.getStatus() != AccountStatus.ACTIVE) {
            throw new LedgerException(ErrorCode.ACCOUNT_BLOCKED, "Account is blocked: " + account.getId());
        }
        if (!account.getCurrency().equals(currency)) {
            throw new LedgerException(ErrorCode.CURRENCY_MISMATCH,
                    "Account %s operates in %s, not %s".formatted(account.getId(), account.getCurrency(), currency));
        }
    }

    private record AccountPair(Account debited, Account credited) {
    }
}
