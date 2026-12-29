package com.ledgercore.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ledgercore.shared.ErrorCode;
import com.ledgercore.shared.LedgerException;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AccountTest {

    @Test
    void creditIncreasesAndDebitDecreasesBalanceExactly() {
        Account account = account(AccountType.CUSTOMER);

        account.credit(new BigDecimal("0.3000"));
        account.debit(new BigDecimal("0.1000"));

        assertThat(account.getBalance()).isEqualTo(new BigDecimal("0.2000"));
    }

    @Test
    void customerCannotGoNegativeAndKeepsBalanceWhenRejected() {
        Account account = account(AccountType.CUSTOMER);
        account.credit(new BigDecimal("10.0000"));

        assertThatThrownBy(() -> account.debit(new BigDecimal("10.0001")))
                .isInstanceOfSatisfying(LedgerException.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.INSUFFICIENT_FUNDS));
        assertThat(account.getBalance()).isEqualTo(new BigDecimal("10.0000"));
    }

    @Test
    void clearingAccountMayGoNegative() {
        Account account = account(AccountType.CLEARING);

        account.debit(new BigDecimal("50.0000"));

        assertThat(account.getBalance()).isEqualTo(new BigDecimal("-50.0000"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1"})
    void rejectsNonPositiveAmounts(String amount) {
        Account account = account(AccountType.CLEARING);

        assertThatThrownBy(() -> account.debit(new BigDecimal(amount))).isInstanceOf(LedgerException.class);
        assertThatThrownBy(() -> account.credit(new BigDecimal(amount))).isInstanceOf(LedgerException.class);
    }

    private static Account account(AccountType type) {
        return new Account("Ana", "00000000000", type, "BRL", Instant.now());
    }
}
