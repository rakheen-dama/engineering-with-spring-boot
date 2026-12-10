package com.engineeringwithspringboot.apidesign.access;

import com.engineeringwithspringboot.apidesign.booking.Booking;
import com.engineeringwithspringboot.apidesign.catalog.Venue;
import com.engineeringwithspringboot.apidesign.security.Caller;

/**
 * Episode 8: what an authenticated caller may do. The security chain has already answered "who is this?"
 * (authentication); this answers "may they do this, to this?" (authorization). Beans are named by {@code ?access=}.
 */
public interface AccessPolicy {

    String PARAMETER = "access";
    String DEFAULT = "role-and-owner";

    boolean mayBook(Caller caller);

    /** Read or cancel this booking. A booking the caller may not see is reported as not found. */
    boolean maySee(Caller caller, Booking booking);

    /** List this user's bookings. */
    boolean mayList(Caller caller, String user);

    boolean mayCreateEventAt(Caller caller, Venue venue);

    boolean mayReadSalesOf(Caller caller, Venue venue);

    /** The cross-venue sales report, for reporting partners. */
    boolean mayReadReports(Caller caller);
}
