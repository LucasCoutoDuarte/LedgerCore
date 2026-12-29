package com.ledgercore.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import com.ledgercore.ledger.DepositRequest;
import com.ledgercore.ledger.LedgerService;
import com.ledgercore.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class IdempotencyIT extends IntegrationTest {

    @Autowired
    private StringRedisTemplate redis;
    @Autowired
    private IdempotencyService idempotency;
    @Autowired
    private LedgerService ledger;

    @Test
    void sequentialRetriesReplayTheOriginalResponse() {
        UUID source = createAccountWithBalance("100");
        UUID target = createAccount();
        String key = newKey();

        ResponseEntity<String> first = transfer(key, source, target, "10");
        ResponseEntity<String> retry = transfer(key, source, target, "10");
        ResponseEntity<String> equivalent = transfer(key, source, target, "10.00");

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(first.getHeaders()).doesNotContainKey(IdempotencyService.REPLAYED_HEADER);
        for (ResponseEntity<String> replay : List.of(retry, equivalent)) {
            assertThat(replay.getStatusCode()).isEqualTo(first.getStatusCode());
            assertThat(replay.getBody()).isEqualTo(first.getBody());
            assertThat(replay.getHeaders().getFirst(IdempotencyService.REPLAYED_HEADER)).isEqualTo("true");
        }
        assertThat(balanceOf(source)).isEqualByComparingTo("90");
    }

    @Test
    void simultaneousRequestsWithTheSameKeyDebitOnce() throws Exception {
        UUID source = createAccountWithBalance("100");
        UUID target = createAccount();
        String key = newKey();

        List<Callable<ResponseEntity<String>>> tasks = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            tasks.add(() -> transfer(key, source, target, "10"));
        }
        List<ResponseEntity<String>> responses = runSimultaneously(tasks);

        assertThat(responses).extracting(ResponseEntity::getStatusCode)
                .contains(HttpStatus.CREATED)
                .isSubsetOf(HttpStatus.CREATED, HttpStatus.CONFLICT);
        assertThat(responses).filteredOn(r -> r.getStatusCode() == HttpStatus.CREATED)
                .extracting(ResponseEntity::getBody).containsOnly(transfer(key, source, target, "10").getBody());
        assertThat(balanceOf(source)).isEqualByComparingTo("90");
        assertThat(count("SELECT COUNT(*) FROM transactions WHERE idempotency_key = ?", key)).isEqualTo(1);
    }

    @Test
    void keyReusedWithDifferentPayloadOrOperationIsRejected() {
        UUID source = createAccountWithBalance("100");
        UUID target = createAccount();
        String key = newKey();
        UUID transactionId = transaction(transfer(key, source, target, "10")).id();

        assertError(transfer(key, source, target, "11"), HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_REUSED");
        assertError(reverse(key, transactionId), HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_REUSED");
        assertThat(balanceOf(source)).isEqualByComparingTo("90");
    }

    @Test
    void keyInFlightReturnsConflictWithoutTouchingTheLockOfTheOwner() {
        UUID account = createAccount();
        String key = newKey();
        redis.opsForValue().set(InFlightLock.redisKey(key), "another-request", Duration.ofMinutes(1));

        assertError(deposit(key, account, "10"), HttpStatus.CONFLICT, "REQUEST_IN_PROGRESS");
        assertThat(redis.opsForValue().get(InFlightLock.redisKey(key))).isEqualTo("another-request");
        assertThat(balanceOf(account)).isEqualByComparingTo("0");

        redis.delete(InFlightLock.redisKey(key));
        assertThat(deposit(key, account, "10").getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(redis.hasKey(InFlightLock.redisKey(key))).isFalse();
    }

    @Test
    void failedAttemptDoesNotConsumeTheKey() {
        UUID source = createAccount();
        UUID target = createAccount();
        String key = newKey();

        assertError(transfer(key, source, target, "10"), HttpStatus.UNPROCESSABLE_ENTITY, "INSUFFICIENT_FUNDS");
        transaction(deposit(newKey(), source, "10"));

        assertThat(transfer(key, source, target, "10").getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    @Test
    void postgresStillPreventsDuplicatesWhenTheRedisLockIsLost() {
        UUID account = createAccount();
        String key = newKey();
        DepositRequest request = new DepositRequest(account, new BigDecimal("50.0000"), "BRL");
        AtomicReference<ResponseEntity<String>> winner = new AtomicReference<>();

        // No meio desta execução o lock some e uma concorrente conclui a mesma chave por HTTP.
        ResponseEntity<String> loser = idempotency.execute(key, "DEPOSIT", request, () -> {
            redis.delete(InFlightLock.redisKey(key));
            winner.set(deposit(key, account, "50"));
            return ledger.deposit(key, request);
        });

        assertThat(winner.get().getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(loser.getBody()).isEqualTo(winner.get().getBody());
        assertThat(balanceOf(account)).isEqualByComparingTo("50");
    }
}
