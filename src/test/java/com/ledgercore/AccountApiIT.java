package com.ledgercore;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgercore.ledger.StatementResponse;
import com.ledgercore.ledger.TransactionType;
import com.ledgercore.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class AccountApiIT extends IntegrationTest {

    private static final UUID CLEARING_BRL = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Test
    void statementIsPagedNewestFirstAndFilteredByPeriod() {
        UUID account = createAccountWithBalance("100");
        UUID other = createAccount();
        transaction(transfer(newKey(), account, other, "30"));
        transaction(transfer(newKey(), account, other, "20"));
        LocalDate today = LocalDate.now(ZoneOffset.UTC);

        StatementResponse first = statement(account, "?size=2&from=" + today.minusDays(1) + "&to=" + today.plusDays(1));
        assertThat(first.totalEntries()).isEqualTo(3);
        assertThat(first.totalPages()).isEqualTo(2);
        assertThat(first.entries()).extracting(StatementResponse.Line::balanceAfter)
                .containsExactly(new BigDecimal("50.0000"), new BigDecimal("70.0000"));

        StatementResponse second = statement(account, "?size=2&page=1");
        assertThat(second.entries()).singleElement().satisfies(line -> {
            assertThat(line.transactionType()).isEqualTo(TransactionType.DEPOSIT);
            assertThat(line.balanceAfter()).isEqualByComparingTo("100");
        });

        assertThat(statement(account, "?to=" + today.minusDays(2)).entries()).isEmpty();
    }

    @Test
    void rejectsInvalidMovements() {
        UUID source = createAccountWithBalance("100");
        UUID target = createAccount();
        UUID dollars = createAccount("USD");

        assertThat(transfer(newKey(), source, target, "0").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(transfer(newKey(), source, target, "-1").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(transfer(newKey(), source, target, "0.00001").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(transfer(null, source, target, "1").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertError(transfer(newKey(), source, source, "1"), HttpStatus.UNPROCESSABLE_ENTITY, "SAME_ACCOUNT");
        assertError(transfer(newKey(), source, dollars, "1"), HttpStatus.UNPROCESSABLE_ENTITY, "CURRENCY_MISMATCH");
        assertError(transfer(newKey(), source, target, "100.0001"), HttpStatus.UNPROCESSABLE_ENTITY,
                "INSUFFICIENT_FUNDS");
        assertError(transfer(newKey(), source, UUID.randomUUID(), "1"), HttpStatus.NOT_FOUND, "ACCOUNT_NOT_FOUND");
        assertError(transfer(newKey(), CLEARING_BRL, target, "1"), HttpStatus.UNPROCESSABLE_ENTITY,
                "ACCOUNT_NOT_ELIGIBLE");

        assertThat(balanceOf(source)).isEqualByComparingTo("100");
        assertThat(balanceOf(target)).isEqualByComparingTo("0");
    }

    @Test
    void blockedAccountNeitherSendsNorReceives() {
        UUID blocked = createAccountWithBalance("100");
        UUID active = createAccountWithBalance("100");
        jdbc.update("UPDATE accounts SET status = 'BLOCKED' WHERE id = ?", blocked);

        assertError(transfer(newKey(), blocked, active, "1"), HttpStatus.UNPROCESSABLE_ENTITY, "ACCOUNT_BLOCKED");
        assertError(transfer(newKey(), active, blocked, "1"), HttpStatus.UNPROCESSABLE_ENTITY, "ACCOUNT_BLOCKED");
        assertError(deposit(newKey(), blocked, "1"), HttpStatus.UNPROCESSABLE_ENTITY, "ACCOUNT_BLOCKED");
    }

    @Test
    void validatesAccountCreation() {
        ResponseEntity<String> response = rest.postForEntity("/api/v1/accounts",
                Map.of("ownerName", "", "documentId", "1", "currency", "XQQ"), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).contains("ownerName");

        ResponseEntity<String> unknownCurrency = rest.postForEntity("/api/v1/accounts",
                Map.of("ownerName", "Ana", "documentId", "1", "currency", "XQQ"), String.class);
        assertError(unknownCurrency, HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
    }

    @Test
    void exposesHealthAndSwaggerUi() {
        assertThat(rest.getForEntity("/actuator/health", String.class).getBody()).contains("\"status\":\"UP\"");
        assertThat(rest.getForEntity("/swagger-ui.html", String.class).getStatusCode().isError()).isFalse();
        assertThat(rest.getForEntity("/v3/api-docs", String.class).getBody())
                .contains("/api/v1/transfers", "Idempotency-Key");
    }

    private StatementResponse statement(UUID account, String query) {
        return rest.getForObject("/api/v1/accounts/" + account + "/statement" + query, StatementResponse.class);
    }
}
