package com.engineeringwithspringboot.dynamodb.tickets;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.dynamodb.DynamoDbIntegrationTest;
import com.engineeringwithspringboot.dynamodb.Race;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Episode 5: 50 buyers race for 10 seats. Afterwards the item in DynamoDB must agree with what buyers were told. */
@DynamoDbIntegrationTest
public abstract class TicketSalesContractTest {

    static final int SEATS = 10;
    static final int BUYERS = 50;

    @Autowired Map<String, TicketSales> strategies;
    @Autowired TicketEvents events;

    protected abstract String strategy();

    @Test
    void everyBuyerToldYesHasASeatAndNoSeatIsSoldTwice() throws Exception {
        var event = "event-" + UUID.randomUUID();
        events.open(event, SEATS);
        var toldYes = new AtomicInteger();

        Race.run(BUYERS, buyer -> {
            if (strategies.get(strategy()).buy(event, "buyer-" + buyer)) toldYes.incrementAndGet();
        });

        var state = events.state(event);
        var summary = "told yes: %d, buyers stored: %d, seats_left: %d (of %d seats, %d buyers)"
                .formatted(toldYes.get(), state.buyers().size(), state.seatsLeft(), SEATS, BUYERS);
        assertThat(state.buyers()).as(summary).hasSize(toldYes.get());
        assertThat(toldYes.get()).as(summary).isEqualTo(SEATS);
        assertThat(state.seatsLeft()).as(summary).isZero();
    }
}
