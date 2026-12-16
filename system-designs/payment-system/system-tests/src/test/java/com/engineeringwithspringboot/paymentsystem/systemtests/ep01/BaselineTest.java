package com.engineeringwithspringboot.paymentsystem.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.paymentsystem.systemtests.support.Cards;
import com.engineeringwithspringboot.paymentsystem.systemtests.support.SystemTest;
import org.junit.jupiter.api.Test;

/**
 * Episode 1: the high-level design end to end. A merchant creates a PaymentIntent, its server charges a card, the
 * network decides, and the merchant reads the status. Every call goes through the gateway; the network's own record
 * says whether money moved.
 */
class BaselineTest extends SystemTest {

    @Test
    void anApprovedCardPaysTheIntent() {
        var intent = api.createIntent(2499);
        var id = intent.path("id").asString();
        assertThat(intent.path("status").asString()).isEqualTo("requires_payment_method");

        var tx = api.charge(id, Cards.APPROVED).ok();

        assertThat(tx.path("status").asString()).isEqualTo("succeeded");
        assertThat(tx.path("last4").asString()).isEqualTo("4242");
        var after = api.intent(id);
        assertThat(after.path("status").asString()).isEqualTo("succeeded");
        assertThat(after.path("transactions")).hasSize(1);
        assertThat(network.charged(id)).as("approvals at the network for this order").isEqualTo(1);
        assertThat(network.authorizations(id).getFirst().path("reference").asString())
                .as("the network knows the authorization by our transaction id").isEqualTo(tx.path("id").asString());
    }

    @Test
    void aDeclinedCardLeavesTheIntentWaitingForAnotherCard() {
        var id = newIntent(1500);

        var declined = api.charge(id, Cards.DECLINED).ok();
        assertThat(declined.path("status").asString()).isEqualTo("failed");
        assertThat(declined.path("declineCode").asString()).isEqualTo("card_declined");
        var intent = api.intent(id);
        assertThat(intent.path("status").asString()).isEqualTo("requires_payment_method");
        assertThat(intent.path("lastError").asString()).isEqualTo("card_declined");

        assertThat(api.charge(id, Cards.APPROVED).ok().path("status").asString()).isEqualTo("succeeded");
        assertThat(api.status(id)).isEqualTo("succeeded");
        assertThat(network.charged(id)).isEqualTo(1);
    }

    @Test
    void aPaidIntentCannotBeChargedAgain() {
        var id = newIntent(900);
        api.charge(id, Cards.APPROVED).ok();

        var again = api.charge(id, Cards.APPROVED);

        assertThat(again.status()).isEqualTo(409);
        assertThat(network.charged(id)).isEqualTo(1);
    }

    @Test
    void aMerchantSeesOnlyItsOwnPayments() {
        var id = newIntent(700);
        var other = otherMerchant();

        assertThat(other.intentResponse(id).status()).isEqualTo(404);
        assertThat(other.charge(id, Cards.APPROVED).status()).isEqualTo(404);
        assertThat(network.authorizations(id)).isEmpty();
    }
}
