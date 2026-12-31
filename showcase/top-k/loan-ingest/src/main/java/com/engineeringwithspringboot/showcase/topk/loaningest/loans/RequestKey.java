package com.engineeringwithspringboot.showcase.topk.loaningest.loans;

import com.engineeringwithspringboot.showcase.topk.loaningest.loans.Loans.Loan;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * What loan-counter knows a request by (contracts/events.md): the desk, its key, and the loans exactly as they were sent. So
 * another desk's same key, or the same key with other loans, is another request, and counts.
 */
final class RequestKey {

    private RequestKey() {
    }

    static String of(String deskId, String idempotencyKey, List<Loan> loans) {
        return deskId + ":" + idempotencyKey + ":" + fingerprint(loans);
    }

    private static String fingerprint(List<Loan> loans) {
        var digest = sha256();
        for (var loan : loans) {
            digest.update(loan.titleId().getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(loan.loanedAt().getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 1);
        }
        return HexFormat.of().formatHex(digest.digest(), 0, 16);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
