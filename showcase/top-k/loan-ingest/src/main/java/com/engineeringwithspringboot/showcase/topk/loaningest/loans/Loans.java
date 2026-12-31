package com.engineeringwithspringboot.showcase.topk.loaningest.loans;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** What a desk hands in. */
record Loans(@ArraySchema(minItems = 1, maxItems = 500) @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<Loan> loans) {

    /** A title and a time. Nothing about who borrowed it: any other field is refused. The time stays as it was sent. */
    record Loan(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, pattern = "^" + Checks.TITLE_ID + "$",
                    description = "It needn't be in the catalogue") String titleId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, pattern = "^" + Checks.TIME + "$",
                    description = "When the book was lent, with Z or an offset") String loanedAt) {
    }
}
