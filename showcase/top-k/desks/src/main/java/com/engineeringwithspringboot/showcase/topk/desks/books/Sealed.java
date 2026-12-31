package com.engineeringwithspringboot.showcase.topk.desks.books;

import com.engineeringwithspringboot.showcase.topk.desks.support.Times;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * What a desk hands in at once, under one key. The same request always reads the same, to the byte: Dueslip knows a repeat by it.
 *
 * @param first one of the first loans: sent whatever is switched
 */
public record Sealed(long id, String deskId, UUID key, List<Loan> loans, boolean first) {

    /** The most that Dueslip takes at once. */
    public static final int MOST = 500;

    /** As contracts/openapi/handing-in.yaml says. No id needs escaping. */
    public byte[] body() {
        return loans.stream().map(loan -> "{\"titleId\":\"" + loan.titleId() + "\",\"loanedAt\":\"" + Times.text(loan.loanedAt()) + "\"}")
                .collect(Collectors.joining(",", "{\"loans\":[", "]}")).getBytes(StandardCharsets.UTF_8);
    }
}
