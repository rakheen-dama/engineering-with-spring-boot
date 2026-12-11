package com.engineeringwithspringboot.dynamodb.bookings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.dynamodb.DynamoDbIntegrationTest;
import com.engineeringwithspringboot.dynamodb.Faults;
import com.engineeringwithspringboot.dynamodb.Race;
import com.engineeringwithspringboot.dynamodb.SimulatedCrash;
import com.engineeringwithspringboot.dynamodb.bookings.Bookings.Outcome;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Episode 6: seats taken, bookings and confirmations always agree, whatever fails in between. */
@DynamoDbIntegrationTest
public abstract class BookingsContractTest {

    @Autowired Map<String, Bookings> strategies;
    @Autowired BookingStore store;
    @Autowired Faults faults;

    protected abstract String strategy();

    Bookings bookings() {
        return strategies.get(strategy());
    }

    String newEvent(int seats) {
        var event = "event-" + UUID.randomUUID();
        store.open(event, seats);
        return event;
    }

    @Test
    void everySeatTakenHasABookingAfterACrash() {
        var event = newEvent(5);
        bookings().book(event, "ana");
        faults.crashAfterSeat("ben");
        assertThatThrownBy(() -> bookings().book(event, "ben")).isInstanceOf(SimulatedCrash.class);
        bookings().book(event, "cy");

        assertThat(5 - store.seatsLeft(event))
                .as("seats taken (from seats_left) vs bookings stored, after a crash between seat and booking")
                .isEqualTo(store.bookings(event));
    }

    @Test
    void aSecondBookingByTheSameBuyerTakesNoSeat() {
        var event = newEvent(5);

        assertThat(bookings().book(event, "ana")).isInstanceOf(Outcome.Booked.class);
        assertThat(bookings().book(event, "ana")).isInstanceOf(Outcome.AlreadyBooked.class);

        assertThat(store.seatsLeft(event)).as("seats left after one booking and one refused repeat").isEqualTo(4);
        assertThat(store.bookings(event)).isEqualTo(1);
    }

    @Test
    void aSoldOutEventSaysSo() {
        var event = newEvent(1);

        assertThat(bookings().book(event, "ana")).isInstanceOf(Outcome.Booked.class);
        assertThat(bookings().book(event, "ben")).isInstanceOf(Outcome.SoldOut.class);
        assertThat(store.bookings(event)).isEqualTo(1);
    }

    @Test
    void racingBuyersNeverOversell() throws Exception {
        var event = newEvent(10);

        Race.run(30, buyer -> bookings().book(event, "buyer-" + buyer));

        assertThat(store.seatsLeft(event)).isZero();
        assertThat(store.bookings(event)).isEqualTo(10);
    }

    @Test
    void theConfirmationIsThereForAStronglyConsistentReadRightAfterBooking() {
        var event = newEvent(5);
        var code = ((Outcome.Booked) bookings().book(event, "ana")).code();

        var strong = store.confirmation(code, true);
        var eventual = store.confirmation(code, false);

        assertThat(strong.value()).hasValueSatisfying(c -> assertThat(c.buyerId()).isEqualTo("ana"));
        assertThat(strong.capacity()).as("strong read units for one small item").isEqualTo(1.0);
        assertThat(strong.capacity()).isEqualTo(2 * eventual.capacity());
    }
}
