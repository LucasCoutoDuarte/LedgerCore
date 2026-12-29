package com.ledgercore.ledger;

import com.ledgercore.idempotency.IdempotencyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Transactions")
@ApiResponse(responseCode = "201", description = "Movimentação concluída (ou resposta original repetida)",
        content = @Content(mediaType = "application/json",
                schema = @Schema(implementation = TransactionResponse.class)))
class TransactionController {

    private static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private final IdempotencyService idempotency;
    private final LedgerService ledger;

    TransactionController(IdempotencyService idempotency, LedgerService ledger) {
        this.idempotency = idempotency;
        this.ledger = ledger;
    }

    @PostMapping("/deposits")
    @Operation(summary = "Deposita em uma conta de cliente, com contrapartida na conta CLEARING da moeda")
    ResponseEntity<String> deposit(@RequestHeader(IDEMPOTENCY_KEY) String key,
            @Valid @RequestBody DepositRequest request) {
        DepositRequest normalized = request.normalized();
        return idempotency.execute(key, "DEPOSIT", normalized, () -> ledger.deposit(key, normalized));
    }

    @PostMapping("/transfers")
    @Operation(summary = "Transfere entre duas contas de cliente")
    ResponseEntity<String> transfer(@RequestHeader(IDEMPOTENCY_KEY) String key,
            @Valid @RequestBody TransferRequest request) {
        TransferRequest normalized = request.normalized();
        return idempotency.execute(key, "TRANSFER", normalized, () -> ledger.transfer(key, normalized));
    }

    @PostMapping("/transactions/{id}/reverse")
    @Operation(summary = "Estorna um depósito ou transferência por lançamento compensatório")
    ResponseEntity<String> reverse(@RequestHeader(IDEMPOTENCY_KEY) String key, @PathVariable UUID id) {
        return idempotency.execute(key, "REVERSAL", id, () -> ledger.reverse(key, id));
    }
}
