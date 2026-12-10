package com.engineeringwithspringboot.apidesign.access;

import static com.engineeringwithspringboot.apidesign.security.Caller.ADMIN;
import static com.engineeringwithspringboot.apidesign.security.Caller.CUSTOMER;
import static com.engineeringwithspringboot.apidesign.security.Caller.PARTNER;
import static com.engineeringwithspringboot.apidesign.security.Caller.VENUE_MANAGER;

import com.engineeringwithspringboot.apidesign.booking.Booking;
import com.engineeringwithspringboot.apidesign.catalog.Venue;
import com.engineeringwithspringboot.apidesign.security.Caller;
import org.springframework.stereotype.Component;

/** The role says what kind of thing a caller may do; ownership says to which objects. Admins may do it to any. */
@Component("role-and-owner")
class RoleAndOwner implements AccessPolicy {

    @Override
    public boolean mayBook(Caller caller) {
        return caller.is(CUSTOMER);
    }

    @Override
    public boolean maySee(Caller caller, Booking booking) {
        return caller.is(ADMIN) || caller.is(CUSTOMER) && booking.user().equals(caller.name());
    }

    @Override
    public boolean mayList(Caller caller, String user) {
        return caller.is(ADMIN) || caller.is(CUSTOMER) && user.equals(caller.name());
    }

    @Override
    public boolean mayCreateEventAt(Caller caller, Venue venue) {
        return caller.is(ADMIN) || caller.is(VENUE_MANAGER) && caller.name().equals(venue.manager());
    }

    @Override
    public boolean mayReadSalesOf(Caller caller, Venue venue) {
        return caller.is(ADMIN) || caller.is(VENUE_MANAGER) && caller.name().equals(venue.manager());
    }

    @Override
    public boolean mayReadReports(Caller caller) {
        return caller.is(PARTNER) || caller.is(ADMIN);
    }
}
