package com.ledgercore.ledger;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Audit")
class ReconciliationController {

    private final ReconciliationService reconciliation;

    ReconciliationController(ReconciliationService reconciliation) {
        this.reconciliation = reconciliation;
    }

    @GetMapping("/api/v1/ledger/reconcile")
    @Operation(summary = "Audita o ledger inteiro: débitos = créditos e saldos = somatório dos lançamentos")
    ReconciliationResponse reconcile() {
        return reconciliation.reconcile();
    }
}
