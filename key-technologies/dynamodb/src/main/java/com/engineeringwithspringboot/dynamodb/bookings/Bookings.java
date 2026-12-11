package com.engineeringwithspringboot.dynamodb.bookings;

/**
 * Episode 6: a booking is three items that must change together: the event's seat count, the booking (one per
 * buyer per event) and its confirmation code, which the confirmation page looks up right after booking.
 */
public interface Bookings {

    sealed interface Outcome {
        record Booked(String code) implements Outcome {
        }

        record SoldOut() implements Outcome {
        }

        record AlreadyBooked() implements Outcome {
        }
    }

    Outcome book(String eventId, String buyerId);
}
