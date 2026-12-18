package com.engineeringwithspringboot.showcase.digitalwallet.funding.webhook;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Api;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.FundingTest;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Ids;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class WebhookTest extends FundingTest {

    @Autowired
    private NetworkEvents events;

    /** J8.4. */
    @Test
    void aWrongSignatureChangesNothing() {
        var ada = person(0);
        var id = api.topUp(ada, "k", 1_000).text("id");
        NETWORK.settle(id, "succeeded");
        var event = Ids.next("evt_");
        var body = Api.eventBody(event, "charge.succeeded", id);
        long now = Instant.now().getEpochSecond();
        for (var signature : new String[] {null, "", Api.sign("another-secret", now, body), Api.sign(Api.SECRET, now - 400, body),
                Api.sign(Api.SECRET, now, body + " ")}) {
            var reply = api.webhook(signature, body);
            assertThat(reply.status()).isEqualTo(400);
            assertThat(reply.text("code")).isEqualTo("signature-invalid");
        }
        assertThat(count("SELECT count(*) FROM network_events WHERE id = ?", event)).isZero();
        assertThat(questions(id)).isZero();
        assertThat(status(id)).isEqualTo("pending");
    }

    @Test
    void anythingSignedButUnreadableIsRefusedWithoutQuotingIt() {
        long now = Instant.now().getEpochSecond();
        for (var body : new String[] {"secret-text", "{}", "[]", "null", "{\"id\":\"evt_1\",\"type\":\"x\",\"data\":{\"object\":{}}}",
                "{\"id\":\"evt\\u0000\",\"type\":\"x\",\"data\":{\"object\":{\"reference\":\"tu_1\"}}}"}) {
            var reply = api.webhook(Api.sign(Api.SECRET, now, body), body);
            assertThat(reply.status()).as(body).isEqualTo(400);
            assertThat(reply.text("code")).isEqualTo("invalid-request");
            assertThat(reply.body().toString()).doesNotContain("secret-text");
        }
    }

    @Test
    void somethingThatIsNotOursIsStoredAndLoggedOnce(CapturedOutput output) {
        var event = Ids.next("evt_");
        assertThat(api.event(event, "charge.succeeded", "tu_000000000000000000000000").status()).isEqualTo(204);
        assertThat(api.event(event, "charge.succeeded", "tu_000000000000000000000000").status()).isEqualTo(204);
        assertThat(api.event("payout.paid", "something-else").status()).isEqualTo(204);
        assertThat(count("SELECT count(*) FROM network_events WHERE id = ?", event)).isOne();
        assertThat(output.getAll().lines().filter(line -> line.contains(event))).hasSize(1);
    }

    @Test
    void eventsAreForgottenAfterThirtyDays() {
        var old = Ids.next("evt_");
        var recent = Ids.next("evt_");
        for (var event : new String[] {old, recent}) {
            api.event(event, "charge.succeeded", "tu_000000000000000000000000");
        }
        jdbc.sql("UPDATE network_events SET received_at = now() - interval '31 days' WHERE id = ?").param(old).update();
        jdbc.sql("UPDATE network_events SET received_at = now() - interval '29 days' WHERE id = ?").param(recent).update();
        events.deleteOld();
        assertThat(count("SELECT count(*) FROM network_events WHERE id = ?", old)).isZero();
        assertThat(count("SELECT count(*) FROM network_events WHERE id = ?", recent)).isOne();
    }
}
