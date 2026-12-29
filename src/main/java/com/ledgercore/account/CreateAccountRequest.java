package com.ledgercore.account;

import com.ledgercore.shared.Money;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateAccountRequest(
        @NotBlank @Size(max = 120) String ownerName,
        @NotBlank @Size(max = 20) String documentId,
        @Schema(description = "ISO-4217", defaultValue = Money.DEFAULT_CURRENCY)
        @Pattern(regexp = "[A-Z]{3}") String currency) {

    public CreateAccountRequest {
        currency = currency == null ? Money.DEFAULT_CURRENCY : currency;
    }
}
