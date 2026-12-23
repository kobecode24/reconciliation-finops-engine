package com.finops.gateway.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Request for a pre-signed upload URL. The file extension is checked by FileValidationService.
 *
 * @param accountId      account of the statement, together with {@code side}
 * @param side           BANK or ERP
 * @param openingBalance optional, for formats that carry no balances (CSV, XLSX)
 * @param closingBalance optional, see {@code openingBalance}
 */
public record InitiateUploadRequest(
        @NotBlank(message = "Filename is required")
        @Size(max = 200, message = "Filename is too long")
        @Pattern(regexp = "[^/\\\\\\p{Cntrl}]*", message = "Filename contains invalid characters")
        String filename,

        @Positive(message = "File size must be positive")
        long sizeBytes,

        UUID accountId,

        @Pattern(regexp = "BANK|ERP", message = "Side must be BANK or ERP")
        String side,

        BigDecimal openingBalance,
        BigDecimal closingBalance
) {
    @AssertTrue(message = "Account and side must be given together")
    public boolean isAccountAndSideConsistent() {
        return (accountId == null) == (side == null);
    }

    @AssertTrue(message = "Opening and closing balance must be given together")
    public boolean isBalancesConsistent() {
        return (openingBalance == null) == (closingBalance == null);
    }
}
