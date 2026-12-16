package com.engineeringwithspringboot.digitalwallet.notification;

import java.util.UUID;

/** Test seam: episode 6 holds a notification here to make the service slow. */
public interface NotificationHooks {

    void beforeStore(UUID transactionId);
}
