package com.engineeringwithspringboot.paymentsystem.network;

import com.engineeringwithspringboot.paymentsystem.network.Authorization.Status;
import java.time.Instant;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Component;

/**
 * The network's records: every authorization by reference. An authorization repeated under the same reference gets
 * the first answer again (duplicate detection), so a retry by the acquirer can't approve twice. Different references
 * are different authorizations, even for the same order and amount: that is how a customer ends up charged twice.
 */
@Component
public class Network {

    private final Map<String, Authorization> byReference = new ConcurrentHashMap<>();
    /** References left out of the settlement file (episode 10: an approval the network never pays for). */
    private final java.util.Set<String> omitted = ConcurrentHashMap.newKeySet();
    private final InstantSource clock;

    Network(InstantSource clock) {
        this.clock = clock;
    }

    public record AuthorizationRequest(String reference, String order, String merchant, String pan, int expMonth,
                                       int expYear, long amount, String currency) {
    }

    /** The issuer's decision, by test card number (as Stripe's test cards): ...0002 declines, ...9995 lacks funds. */
    Authorization authorize(AuthorizationRequest request) {
        return byReference.computeIfAbsent(request.reference(), reference -> {
            var pan = request.pan() == null ? "" : request.pan().replace(" ", "");
            String decline = pan.endsWith("0002") ? "card_declined"
                    : pan.endsWith("9995") ? "insufficient_funds"
                    : pan.length() < 12 ? "invalid_number"
                    : null;
            var last4 = pan.length() >= 4 ? pan.substring(pan.length() - 4) : pan;
            return new Authorization(reference, request.order(), request.merchant(), last4, request.amount(),
                    request.currency(), decline == null ? Status.APPROVED : Status.DECLINED,
                    decline == null ? authCode() : null, decline, clock.instant());
        });
    }

    Optional<Authorization> find(String reference) {
        return Optional.ofNullable(byReference.get(reference));
    }

    /**
     * Voids an approval: the issuer releases the hold, and it leaves the settlement file. A reversal for a reference
     * not seen yet is kept (empty: nothing was voided), so an authorization that arrives late is refused, as a
     * network matches a reversal to its original whichever comes first.
     */
    Optional<Authorization> reverse(String reference) {
        var existed = byReference.containsKey(reference);
        var after = byReference.compute(reference, (r, a) -> a == null
                ? new Authorization(r, null, null, null, 0, null, Status.REVERSED, null, "reversed", clock.instant())
                : a.status() == Status.APPROVED ? a.reversed() : a);
        return existed ? Optional.of(after) : Optional.empty();
    }

    List<Authorization> forOrder(String order) {
        return byReference.values().stream().filter(a -> order.equals(a.order()))
                .sorted(java.util.Comparator.comparing(Authorization::at)).toList();
    }

    /** What settles for {@code date} (UTC): approvals of that day not reversed, up to now. */
    List<Authorization> settling(LocalDate date) {
        var from = date.atStartOfDay(ZoneOffset.UTC).toInstant();
        var to = date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        return byReference.values().stream()
                .filter(a -> a.status() == Status.APPROVED && !a.at().isBefore(from) && a.at().isBefore(to))
                .filter(a -> !omitted.contains(a.reference()))
                .sorted(java.util.Comparator.comparing(Authorization::at)).toList();
    }

    void omitFromSettlement(String reference) {
        omitted.add(reference);
    }

    Instant now() {
        return clock.instant();
    }

    private static String authCode() {
        return String.format("%06d", ThreadLocalRandom.current().nextInt(1_000_000));
    }
}
