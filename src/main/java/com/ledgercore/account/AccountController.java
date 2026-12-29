package com.ledgercore.account;

import com.ledgercore.ledger.StatementResponse;
import com.ledgercore.ledger.StatementService;
import com.ledgercore.shared.ErrorCode;
import com.ledgercore.shared.LedgerException;
import com.ledgercore.shared.Money;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/accounts")
@Tag(name = "Accounts")
class AccountController {

    private final AccountRepository accounts;
    private final StatementService statements;

    AccountController(AccountRepository accounts, StatementService statements) {
        this.accounts = accounts;
        this.statements = statements;
    }

    @PostMapping
    @Operation(summary = "Cria uma conta de cliente com saldo zero")
    ResponseEntity<AccountResponse> create(@Valid @RequestBody CreateAccountRequest request) {
        Account account = accounts.save(new Account(request.ownerName(), request.documentId(), AccountType.CUSTOMER,
                Money.requireIsoCurrency(request.currency()), Instant.now().truncatedTo(ChronoUnit.MICROS)));
        return ResponseEntity.created(URI.create("/api/v1/accounts/" + account.getId()))
                .body(AccountResponse.from(account));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Consulta saldo e status")
    AccountResponse get(@PathVariable UUID id) {
        return accounts.findById(id).map(AccountResponse::from)
                .orElseThrow(() -> new LedgerException(ErrorCode.ACCOUNT_NOT_FOUND, "Account not found: " + id));
    }

    @GetMapping("/{id}/statement")
    @Operation(summary = "Extrato paginado, do lançamento mais recente para o mais antigo",
            description = "`from` e `to` são datas inclusivas, interpretadas em UTC.")
    StatementResponse statement(@PathVariable UUID id,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return statements.statement(id, from, to, page, size);
    }
}
