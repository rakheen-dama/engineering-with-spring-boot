package com.engineeringwithspringboot.showcase.digitalwallet.funding.methods;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.clients.NetworkClient;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.clients.NoAnswer;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Ids;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Refused.Code;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** People's linked cards and banks. The number behind one is the network's secret: we only ever get its last digits. */
@Component
public class PaymentMethods {

    public record Linking(PaymentMethod method, boolean isNew) {
    }

    private static final String COLUMNS = "SELECT id, network_id, kind, brand, last4, created_at FROM payment_methods ";

    private final JdbcClient jdbc;
    private final NetworkClient network;

    PaymentMethods(JdbcClient jdbc, NetworkClient network) {
        this.jdbc = jdbc;
        this.network = network;
    }

    public Linking link(String userId, String token) {
        NetworkClient.Linked linked;
        try {
            linked = network.link(token);
        } catch (NoAnswer e) {
            throw new Refused(Code.NETWORK_UNAVAILABLE, "the payment network isn't answering; nothing was linked");
        }
        boolean isNew = jdbc.sql("""
                INSERT INTO payment_methods (id, user_id, network_id, kind, brand, last4) VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id, network_id) DO NOTHING""")
                .params(Ids.next("pm_"), userId, linked.id(), linked.kind(), linked.brand(), linked.last4())
                .update() == 1;
        return new Linking(jdbc.sql(COLUMNS + "WHERE user_id = ? AND network_id = ?").params(userId, linked.id())
                .query(PaymentMethod.class).single(), isNew);
    }

    public List<PaymentMethod> of(String userId) {
        return jdbc.sql(COLUMNS + "WHERE user_id = ? ORDER BY created_at, id").param(userId)
                .query(PaymentMethod.class).list();
    }

    /** Theirs, and of the kind that is needed; anything else is refused alike. */
    public PaymentMethod usable(String userId, String id, String kind) {
        Optional<PaymentMethod> found = jdbc.sql(COLUMNS + "WHERE id = ? AND user_id = ? AND kind = ?")
                .params(id, userId, kind).query(PaymentMethod.class).optional();
        return found.orElseThrow(() -> new Refused(Code.PAYMENT_METHOD_UNUSABLE,
                "this is not a " + kind + " you have linked"));
    }
}
