package com.engineeringwithspringboot.showcase.digitalwallet.funding.clients;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.FundingProperties;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Http;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * The payment network (contracts/openapi/network-api.yaml). Our id is the key and the reference of every charge and
 * payout, so however often one is sent, it happens once, and can be found again.
 */
@Component
public class NetworkClient {

    private static final Set<String> REFUSALS = Set.of("charge-refused", "payout-refused");

    private static final Set<String> KINDS = Set.of("card", "bank");
    private static final Pattern LAST4 = Pattern.compile("[0-9]{4}");

    /** The network's card or bank behind a one-time token. Anything but four digits is not for us to have. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Linked(String id, String kind, String brand, String last4) {

        boolean usable() {
            return id != null && kind != null && KINDS.contains(kind) && brand != null && brand.length() <= 40
                    && last4 != null && LAST4.matcher(last4).matches();
        }
    }

    /** A charge or a payout, as it is now; {@code amount} is what was really taken or paid. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Transfer(String id, String reference, Long amount, String status, String failureCode) {

        boolean usable() {
            return id != null && reference != null && amount != null && status != null;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Transfers(List<Transfer> items, String next) {

        boolean usable() {
            return items != null && items.stream().allMatch(Transfer::usable);
        }
    }

    public enum What {
        CHARGE("/v1/charges"), PAYOUT("/v1/payouts");

        private final String path;

        What(String path) {
            this.path = path;
        }
    }

    record Create(long amount, String paymentMethod, String reference) {
    }

    private final Upstream network = new Upstream(LoggerFactory.getLogger(NetworkClient.class), "the payment network",
            REFUSALS);
    private final RestClient links;
    private final RestClient charges;
    private final RestClient payouts;
    private final RestClient lookups;

    NetworkClient(RestClient.Builder builder, FundingProperties properties) {
        var settings = properties.network();
        this.links = client(builder, settings, settings.linkTimeout());
        this.charges = client(builder, settings, settings.chargeTimeout());
        this.payouts = client(builder, settings, settings.payoutTimeout());
        this.lookups = client(builder, settings, settings.lookupTimeout());
    }

    private static RestClient client(RestClient.Builder builder, FundingProperties.Network settings, Duration deadline) {
        return Http.client(builder.clone().defaultHeader("X-Caller-Token", settings.token()), settings.url(),
                settings.connectTimeout(), deadline);
    }

    public Linked link(String token) {
        return network.ask(() -> {
            var linked = links.post().uri("/v1/payment-methods").body(Map.of("token", token)).retrieve().body(Linked.class);
            return linked != null && linked.usable() ? linked : null;
        });
    }

    /** Two tries under one key. */
    public Transfer charge(String reference, long amount, String paymentMethod) {
        return network.askTwice(() -> create(charges, What.CHARGE, new Create(amount, paymentMethod, reference)));
    }

    /** One try: no answer means nobody knows, and the next thing to do is ask. */
    public Transfer payout(String reference, long amount, String paymentMethod) {
        return network.ask(() -> create(payouts, What.PAYOUT, new Create(amount, paymentMethod, reference)));
    }

    private static Transfer create(RestClient http, What what, Create body) {
        var created = http.post().uri(what.path).header("Idempotency-Key", body.reference()).body(body).retrieve()
                .body(Transfer.class);
        return created != null && created.usable() ? created : null;
    }

    /** Empty: the network has never heard of it. */
    public Optional<Transfer> find(What what, String reference) {
        return page(what.path + "?reference={reference}", reference).items().stream()
                .filter(found -> found.reference().equals(reference)).findFirst();
    }

    /** All of them, oldest first, a page at a time; {@code after} null for the first. */
    public Transfers all(What what, String after, int limit) {
        return after == null ? page(what.path + "?limit={limit}", limit)
                : page(what.path + "?limit={limit}&after={after}", limit, after);
    }

    private Transfers page(String uri, Object... parameters) {
        return network.ask(() -> {
            var page = lookups.get().uri(uri, parameters).retrieve().body(Transfers.class);
            return page != null && page.usable() ? page : null;
        });
    }
}
