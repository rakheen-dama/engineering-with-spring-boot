package com.engineeringwithspringboot.apidesign.booking;

import org.springframework.stereotype.Component;

@Component
class NoObserver implements BookingObserver {

    @Override
    public void committed(Booking booking) {
    }
}
