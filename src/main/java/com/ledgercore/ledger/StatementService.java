package com.ledgercore.ledger;

import com.ledgercore.account.AccountRepository;
import com.ledgercore.shared.ErrorCode;
import com.ledgercore.shared.LedgerException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StatementService {

    private static final LocalDate MIN_DATE = LocalDate.of(1970, 1, 1);
    private static final LocalDate MAX_DATE = LocalDate.of(9999, 12, 30);

    private final AccountRepository accounts;
    private final LedgerEntryRepository entries;

    StatementService(AccountRepository accounts, LedgerEntryRepository entries) {
        this.accounts = accounts;
        this.entries = entries;
    }

    @Transactional(readOnly = true)
    public StatementResponse statement(UUID accountId, LocalDate from, LocalDate to, int page, int size) {
        Instant start = startOfDay(from == null ? MIN_DATE : from);
        Instant end = startOfDay((to == null ? MAX_DATE : to).plusDays(1));
        if (!start.isBefore(end)) {
            throw new LedgerException(ErrorCode.INVALID_REQUEST, "'from' must not be after 'to'");
        }
        if (!accounts.existsById(accountId)) {
            throw new LedgerException(ErrorCode.ACCOUNT_NOT_FOUND, "Account not found: " + accountId);
        }
        Page<StatementResponse.Line> result =
                entries.findStatement(accountId, start, end, PageRequest.of(page, size));
        return new StatementResponse(accountId, page, size, result.getTotalElements(), result.getTotalPages(),
                result.getContent());
    }

    private static Instant startOfDay(LocalDate date) {
        return date.atStartOfDay(ZoneOffset.UTC).toInstant();
    }
}
