package com.engineeringwithspringboot.webhooks.orders.publish;

import com.engineeringwithspringboot.webhooks.orders.OrderEvent;

/**
 * Test seam (episode 2): runs after an order's transaction commits and before anything else happens. The system
 * tests implement it to stand in for a crash at exactly that point. No bean in the application.
 */
public interface CommitHook {

    CommitHook NONE = event -> { };

    void afterCommit(OrderEvent event);
}
