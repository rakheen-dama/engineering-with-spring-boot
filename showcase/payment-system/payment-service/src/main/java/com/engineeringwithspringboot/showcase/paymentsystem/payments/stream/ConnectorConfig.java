package com.engineeringwithspringboot.showcase.paymentsystem.payments.stream;

import com.engineeringwithspringboot.showcase.paymentsystem.payments.PaymentsProperties;
import java.util.LinkedHashMap;
import java.util.Map;

/** The Debezium connector's configuration (contracts/events.md has the same, as proven against the real stack). */
final class ConnectorConfig {

    private ConnectorConfig() {
    }

    static Map<String, String> of(PaymentsProperties.ChangeStream stream) {
        var c = new LinkedHashMap<String, String>();
        c.put("connector.class", "io.debezium.connector.postgresql.PostgresConnector");
        c.put("plugin.name", "pgoutput");
        c.put("database.hostname", stream.databaseHost());
        c.put("database.port", String.valueOf(stream.databasePort()));
        c.put("database.dbname", stream.databaseName());
        c.put("database.user", stream.databaseUser());
        // Kafka Connect keeps this config in a topic and shows it over REST: it gets a placeholder, and fills in the
        // password from its own environment.
        c.put("database.password", "${env:PAYMENTS_CDC_PASSWORD}");
        c.put("topic.prefix", stream.topicPrefix());
        c.put("slot.name", stream.slot());
        c.put("publication.name", "payments");
        c.put("publication.autocreate.mode", "disabled");          // Flyway made it, as the tables' owner
        c.put("table.include.list", "public.payment_intents,public.transactions");
        // Every change of one payment under one key, the intent's id: in one partition per table, so in order.
        c.put("message.key.columns", "public.payment_intents:id;public.transactions:payment_intent_id");
        c.put("topic.creation.default.partitions", String.valueOf(stream.partitions()));
        c.put("topic.creation.default.replication.factor", String.valueOf(stream.topicReplicas()));
        c.put("poll.interval.ms", "50");
        // The server's databases share one WAL, and the slot lets go of it only when this one has a change to confirm.
        // The heartbeat makes one while payments are quiet. It also gets a position saved before the first payment.
        c.put("heartbeat.interval.ms", String.valueOf(stream.heartbeat().toMillis()));
        c.put("heartbeat.action.query", "UPDATE cdc_heartbeat SET at = now() WHERE id = 1");
        c.put("key.converter", "org.apache.kafka.connect.json.JsonConverter");
        c.put("key.converter.schemas.enable", "false");
        c.put("value.converter", "org.apache.kafka.connect.json.JsonConverter");
        c.put("value.converter.schemas.enable", "false");
        return c;
    }
}
