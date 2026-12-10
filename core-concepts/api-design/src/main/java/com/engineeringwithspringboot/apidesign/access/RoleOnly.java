package com.engineeringwithspringboot.apidesign.access;

import static com.engineeringwithspringboot.apidesign.security.Caller.ADMIN;
import static com.engineeringwithspringboot.apidesign.security.Caller.CUSTOMER;
import static com.engineeringwithspringboot.apidesign.security.Caller.PARTNER;
import static com.engineeringwithspringboot.apidesign.security.Caller.VENUE_MANAGER;

import com.engineeringwithspringboot.apidesign.booking.Booking;
import com.engineeringwithspringboot.apidesign.catalog.Venue;
import com.engineeringwithspringboot.apidesign.security.Caller;
import org.springframework.stereotype.Component;

/**
 * ❌ RBAC alone: the right kind of caller, but any object. A customer may see bookings, so alice may see bob's;
 * a venue manager may read sales, so manager-a reads venue B's. (OWASP API Security's #1: broken object level
 * authorization.)
 */
@Component("role-only")
class RoleOnly implements AccessPolicy {

    @Override
    public boolean mayBook(Caller caller) {
        return caller.is(CUSTOMER);
    }

    @Override
    public boolean maySee(Caller caller, Booking booking) {
        return caller.is(CUSTOMER) || caller.is(ADMIN);
    }

    @Override
    public boolean mayList(Caller caller, String user) {
        return caller.is(CUSTOMER) || caller.is(ADMIN);
    }

    @Override
    public boolean mayCreateEventAt(Caller caller, Venue venue) {
        return caller.is(VENUE_MANAGER) || caller.is(ADMIN);
    }

    @Override
    public boolean mayReadSalesOf(Caller caller, Venue venue) {
        return caller.is(VENUE_MANAGER) || caller.is(ADMIN);
    }

    @Override
    public boolean mayReadReports(Caller caller) {
        return caller.is(PARTNER) || caller.is(ADMIN);
    }
}
