package com.ledgercore.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ledgercore.account.AccountResponse;
import com.ledgercore.ledger.ReconciliationResponse;
import com.ledgercore.ledger.TransactionResponse;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.RabbitMQContainer;

/**
 * Base dos testes de integração: aplicação completa, HTTP real e PostgreSQL, Redis e RabbitMQ reais.
 * O banco não é limpo entre testes (ledger_entries não aceita DELETE nem TRUNCATE): cada teste usa contas
 * novas, e todos terminam conferindo a reconciliação do ledger inteiro.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = "spring.testcontainers.beans.startup=parallel")
@Import(IntegrationTest.Containers.class)
public abstract class IntegrationTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class Containers {

        @Bean
        @ServiceConnection
        PostgreSQLContainer<?> postgres() {
            return new PostgreSQLContainer<>("postgres:16-alpine");
        }

        @Bean
        @ServiceConnection
        RabbitMQContainer rabbit() {
            return new RabbitMQContainer("rabbitmq:3.13-management-alpine");
        }

        @Bean
        @ServiceConnection(name = "redis")
        GenericContainer<?> redis() {
            return new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
        }
    }

    @Autowired
    protected TestRestTemplate rest;
    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected ObjectMapper objectMapper;

    @AfterEach
    void ledgerIsAlwaysConsistent() {
        ReconciliationResponse report =
                rest.getForObject("/api/v1/ledger/reconcile", ReconciliationResponse.class);
        assertThat(report.accountMismatches()).isEmpty();
        assertThat(report.unbalancedTransactions()).isEmpty();
        assertThat(report.totalDebits()).isEqualByComparingTo(report.totalCredits());
        assertThat(report.consistent()).isTrue();
    }

    protected UUID createAccount() {
        return createAccount("BRL");
    }

    protected UUID createAccount(String currency) {
        ResponseEntity<AccountResponse> response = rest.postForEntity("/api/v1/accounts",
                Map.of("ownerName", "Titular de Teste", "documentId", "00000000000", "currency", currency),
                AccountResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().id();
    }

    protected UUID createAccountWithBalance(String balance) {
        UUID id = createAccount();
        assertThat(deposit(newKey(), id, balance).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return id;
    }

    protected ResponseEntity<String> deposit(String key, UUID accountId, String amount) {
        return post("/api/v1/deposits", key, Map.of("accountId", accountId, "amount", new BigDecimal(amount)));
    }

    protected ResponseEntity<String> transfer(String key, UUID source, UUID target, String amount) {
        return post("/api/v1/transfers", key, Map.of("sourceAccountId", source, "targetAccountId", target,
                "amount", new BigDecimal(amount)));
    }

    protected ResponseEntity<String> reverse(String key, UUID transactionId) {
        return post("/api/v1/transactions/" + transactionId + "/reverse", key, null);
    }

    protected ResponseEntity<String> post(String path, String key, Object body) {
        HttpHeaders headers = new HttpHeaders();
        if (key != null) {
            headers.set("Idempotency-Key", key);
        }
        return rest.postForEntity(path, new HttpEntity<>(body, headers), String.class);
    }

    protected TransactionResponse transaction(ResponseEntity<String> response) {
        assertThat(response.getStatusCode()).as(response.getBody()).isEqualTo(HttpStatus.CREATED);
        try {
            return objectMapper.readValue(response.getBody(), TransactionResponse.class);
        } catch (JsonProcessingException e) {
            throw new AssertionError("Unexpected body: " + response.getBody(), e);
        }
    }

    protected void assertError(ResponseEntity<String> response, HttpStatus status, String code) {
        assertThat(response.getStatusCode()).as(response.getBody()).isEqualTo(status);
        assertThat(response.getBody()).contains("\"code\":\"" + code + "\"");
    }

    protected BigDecimal balanceOf(UUID accountId) {
        return rest.getForObject("/api/v1/accounts/" + accountId, AccountResponse.class).balance();
    }

    protected int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    protected static String newKey() {
        return UUID.randomUUID().toString();
    }

    /** Dispara todas as tarefas no mesmo instante, uma thread por tarefa. */
    protected static <T> List<T> runSimultaneously(List<Callable<T>> tasks) throws Exception {
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<T>> futures = new ArrayList<>();
            for (Callable<T> task : tasks) {
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return task.call();
                }));
            }
            ready.await();
            start.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        }
    }
}
