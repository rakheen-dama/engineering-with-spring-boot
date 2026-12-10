package com.engineeringwithspringboot.apidesign.inventory;

import java.util.List;
import java.util.Map;

/**
 * Episode 4: how the booking side asks the inventory service which seats are free. Beans are named by strategy.
 * Same question, same answer; what differs is what crosses the network.
 */
public interface SeatChecker {

    Map<Long, Boolean> check(long eventId, List<Long> ticketIds);
}
