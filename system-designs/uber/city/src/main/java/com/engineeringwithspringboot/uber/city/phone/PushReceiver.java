package com.engineeringwithspringboot.uber.city.phone;

import org.springframework.stereotype.Component;

/** Brings a push to its phone, if there is one. */
@Component
public class PushReceiver {

    private final Phones phones;

    PushReceiver(Phones phones) {
        this.phones = phones;
    }

    public void deliver(String driverId, Offer offer) {
        phones.find(driverId).ifPresent(phone -> phone.receive(offer));
    }
}
