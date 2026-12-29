package com.ledgercore;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgercore.support.IntegrationTest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;

class ConcurrencyIT extends IntegrationTest {

    @Test
    void concurrentTransfersNeverOverdrawTheSameAccount() throws Exception {
        UUID source = createAccountWithBalance("100");
        UUID target = createAccount();

        // 40 pedidos de 10 disputam saldo para apenas 10 deles.
        List<Callable<ResponseEntity<String>>> tasks = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            tasks.add(() -> transfer(newKey(), source, target, "10"));
        }
        List<ResponseEntity<String>> responses = runSimultaneously(tasks);

        assertThat(responses).filteredOn(r -> r.getStatusCode() == HttpStatus.CREATED).hasSize(10);
        assertThat(responses).filteredOn(r -> r.getStatusCode() != HttpStatus.CREATED).hasSize(30)
                .allSatisfy(r -> assertError(r, HttpStatus.UNPROCESSABLE_ENTITY, "INSUFFICIENT_FUNDS"));
        assertThat(balanceOf(source)).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(balanceOf(target)).isEqualByComparingTo("100");
        assertThat(count("SELECT COUNT(*) FROM ledger_entries WHERE account_id = ? AND balance_after < 0", source))
                .isZero();
    }

    @Test
    void crossTransfersCompleteWithoutDeadlock() throws Exception {
        UUID a = createAccountWithBalance("1000");
        UUID b = createAccountWithBalance("1000");
        int deadlocksBefore = deadlocks();

        List<Callable<HttpStatusCode>> tasks = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            tasks.add(() -> transfer(newKey(), a, b, "7").getStatusCode());
            tasks.add(() -> transfer(newKey(), b, a, "3").getStatusCode());
        }

        assertThat(runSimultaneously(tasks)).containsOnly(HttpStatus.CREATED);
        assertThat(balanceOf(a)).isEqualByComparingTo("800");
        assertThat(balanceOf(b)).isEqualByComparingTo("1200");
        assertThat(deadlocks()).isEqualTo(deadlocksBefore);
    }

    /** Repetido porque um ciclo de locks depende do entrelaçamento; o consumidor de eventos roda ao mesmo tempo. */
    @RepeatedTest(5)
    void depositsTransfersAndReversalsMixWithoutDeadlock() throws Exception {
        UUID a = createAccountWithBalance("1000");
        UUID b = createAccountWithBalance("1000");
        List<UUID> reversible = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            reversible.add(transaction(transfer(newKey(), a, b, "5")).id());
        }

        List<Callable<HttpStatusCode>> tasks = new ArrayList<>();
        for (UUID id : reversible) {
            tasks.add(() -> reverse(newKey(), id).getStatusCode());
            tasks.add(() -> deposit(newKey(), a, "1").getStatusCode());
            tasks.add(() -> transfer(newKey(), b, a, "2").getStatusCode());
        }

        assertThat(runSimultaneously(tasks)).containsOnly(HttpStatus.CREATED);
        assertThat(balanceOf(a)).isEqualByComparingTo("1030");
        assertThat(balanceOf(b)).isEqualByComparingTo("980");
    }

    private int deadlocks() {
        return count("SELECT deadlocks FROM pg_stat_database WHERE datname = current_database()");
    }
}
