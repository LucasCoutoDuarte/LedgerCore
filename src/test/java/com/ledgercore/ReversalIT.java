package com.ledgercore;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgercore.ledger.TransactionResponse;
import com.ledgercore.ledger.TransactionType;
import com.ledgercore.support.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class ReversalIT extends IntegrationTest {

    @Test
    void reversalPostsBalancedCompensatingEntriesAndKeepsTheOriginals() {
        UUID source = createAccountWithBalance("100");
        UUID target = createAccount();
        TransactionResponse original = transaction(transfer(newKey(), source, target, "40"));

        TransactionResponse reversal = transaction(reverse(newKey(), original.id()));

        assertThat(reversal.type()).isEqualTo(TransactionType.REVERSAL);
        assertThat(reversal.referenceTransactionId()).isEqualTo(original.id());
        assertThat(balanceOf(source)).isEqualByComparingTo("100");
        assertThat(balanceOf(target)).isEqualByComparingTo("0");
        assertThat(entriesOf(original.id())).containsExactly("CREDIT 40.0000 " + target, "DEBIT 40.0000 " + source);
        assertThat(entriesOf(reversal.id())).containsExactly("CREDIT 40.0000 " + source, "DEBIT 40.0000 " + target);
        assertThat(jdbc.queryForObject("SELECT status FROM transactions WHERE id = ?", String.class, original.id()))
                .isEqualTo("REVERSED");
    }

    @Test
    void depositCanBeReversed() {
        UUID account = createAccount();
        TransactionResponse deposit = transaction(deposit(newKey(), account, "25"));

        transaction(reverse(newKey(), deposit.id()));

        assertThat(balanceOf(account)).isEqualByComparingTo("0");
    }

    @Test
    void simultaneousReversalsWithDifferentKeysSucceedOnlyOnce() throws Exception {
        UUID source = createAccountWithBalance("100");
        UUID target = createAccountWithBalance("100");
        UUID original = transaction(transfer(newKey(), source, target, "40")).id();

        List<Callable<ResponseEntity<String>>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            tasks.add(() -> reverse(newKey(), original));
        }
        List<ResponseEntity<String>> responses = runSimultaneously(tasks);

        assertThat(responses).filteredOn(r -> r.getStatusCode() == HttpStatus.CREATED).hasSize(1);
        assertThat(responses).filteredOn(r -> r.getStatusCode() != HttpStatus.CREATED)
                .allSatisfy(r -> assertError(r, HttpStatus.CONFLICT, "ALREADY_REVERSED"));
        assertThat(balanceOf(source)).isEqualByComparingTo("100");
        assertThat(balanceOf(target)).isEqualByComparingTo("100");
    }

    @Test
    void rejectsImpossibleReversals() {
        UUID source = createAccountWithBalance("100");
        UUID target = createAccount();
        UUID third = createAccount();
        UUID original = transaction(transfer(newKey(), source, target, "40")).id();
        TransactionResponse spent = transaction(transfer(newKey(), target, third, "40"));

        assertError(reverse(newKey(), original), HttpStatus.UNPROCESSABLE_ENTITY, "INSUFFICIENT_FUNDS");
        assertError(reverse(newKey(), UUID.randomUUID()), HttpStatus.NOT_FOUND, "TRANSACTION_NOT_FOUND");

        UUID reversal = transaction(reverse(newKey(), spent.id())).id();
        assertError(reverse(newKey(), reversal), HttpStatus.UNPROCESSABLE_ENTITY, "NOT_REVERSIBLE");
        // A tentativa rejeitada não marcou a original como estornada: agora há saldo e ela funciona.
        transaction(reverse(newKey(), original));
    }

    private List<String> entriesOf(UUID transactionId) {
        return jdbc.queryForList("""
                SELECT entry_type || ' ' || amount || ' ' || account_id
                  FROM ledger_entries WHERE transaction_id = ? ORDER BY entry_type""", String.class, transactionId);
    }
}
