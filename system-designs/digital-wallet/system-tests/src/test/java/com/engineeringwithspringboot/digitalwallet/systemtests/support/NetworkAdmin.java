package com.engineeringwithspringboot.digitalwallet.systemtests.support;

import java.net.URI;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** The payment network stand-in's admin API: faults, and what the outside world saw. */
public final class NetworkAdmin {

    private final URI network;

    public NetworkAdmin(URI network) {
        this.network = network;
    }

    /** E.g. {@code faults(Map.of("lostReplies", 1))}: the next charge's or payout's reply is lost. */
    public void faults(Map<String, Integer> faults) {
        Http.post(network.resolve("/admin/faults"), Map.of(), faults).ok();
    }

    public void releaseHeldEvents() {
        Http.post(network.resolve("/admin/webhooks/release"), Map.of(), Map.of()).ok();
    }

    /** {@code charged}, {@code paidOut} (cents that really moved), {@code processing} (not settled yet). */
    public JsonNode totals() {
        return Http.get(network.resolve("/admin/totals")).ok();
    }

    /** The charges the network made for one top-up (its reference). */
    public JsonNode charges(String reference) {
        return Http.get(network.resolve("/v1/charges?reference=" + reference)).ok();
    }

    /** Events about one top-up or payout (its reference) that the wallet acknowledged with a 2xx. */
    public long deliveredFor(String reference) {
        var events = Http.get(network.resolve("/admin/events")).ok();
        return java.util.stream.StreamSupport.stream(events.spliterator(), false)
                .filter(e -> reference.equals(e.path("data").path("object").path("reference").asString()))
                .count();
    }

    public JsonNode payouts(String reference) {
        return Http.get(network.resolve("/v1/payouts?reference=" + reference)).ok();
    }
}
