package com.engineeringwithspringboot.paymentsystem.systemtests.support;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import tools.jackson.databind.JsonNode;

/** The network stand-in's admin API: faults, and what the network did for an order (the contracts' ground truth). */
public final class NetworkAdmin {

    public enum Fault { LOST_RESPONSE, LOST_REQUEST, HOLD }

    private final URI network;

    public NetworkAdmin(URI network) {
        this.network = network;
    }

    public void fault(Fault fault, int count) {
        Http.post(network.resolve("/admin/faults"), Map.of("mode", fault.name(), "count", count)).ok();
    }

    public void release() {
        Http.post(network.resolve("/admin/release"), Map.of()).ok();
    }

    public int held() {
        return Http.get(network.resolve("/admin/held")).ok().path("held").asInt();
    }

    /** Leaves the authorization {@code reference} out of the settlement file: approved, never paid. */
    public void omitFromSettlement(String reference) {
        Http.post(network.resolve("/admin/settlement/omit"), Map.of("reference", reference)).ok();
    }

    /** Every authorization the network has for an order (our PaymentIntent id), oldest first. */
    public List<JsonNode> authorizations(String order) {
        var list = Http.get(network.resolve("/admin/authorizations?order=" + order)).ok();
        return StreamSupport.stream(list.spliterator(), false).toList();
    }

    /** Approvals not reversed: how many times the customer actually paid for this order. */
    public long charged(String order) {
        return authorizations(order).stream().filter(a -> "APPROVED".equals(a.path("status").asString())).count();
    }
}
