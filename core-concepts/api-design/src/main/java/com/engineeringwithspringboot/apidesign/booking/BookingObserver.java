package com.engineeringwithspringboot.apidesign.booking;

/**
 * Called after a booking has committed and before the reply goes out. Production does nothing here; episode 5's
 * test bean holds the first reply until the client has timed out, to make "the request worked but the reply was
 * lost" happen on demand.
 */
public interface BookingObserver {

    void committed(Booking booking);
}
