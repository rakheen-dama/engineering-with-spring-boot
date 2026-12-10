package com.engineeringwithspringboot.apidesign.access;

import com.engineeringwithspringboot.apidesign.booking.Booking;
import com.engineeringwithspringboot.apidesign.catalog.Venue;
import com.engineeringwithspringboot.apidesign.security.Caller;
import org.springframework.stereotype.Component;

/** ❌ "They have a valid token, so let them in": authentication mistaken for authorization. */
@Component("authenticated-only")
class AuthenticatedOnly implements AccessPolicy {

    @Override
    public boolean mayBook(Caller caller) {
        return true;
    }

    @Override
    public boolean maySee(Caller caller, Booking booking) {
        return true;
    }

    @Override
    public boolean mayList(Caller caller, String user) {
        return true;
    }

    @Override
    public boolean mayCreateEventAt(Caller caller, Venue venue) {
        return true;
    }

    @Override
    public boolean mayReadSalesOf(Caller caller, Venue venue) {
        return true;
    }

    @Override
    public boolean mayReadReports(Caller caller) {
        return true;
    }
}
