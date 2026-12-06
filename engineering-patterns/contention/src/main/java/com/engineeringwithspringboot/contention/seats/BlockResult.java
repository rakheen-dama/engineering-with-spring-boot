package com.engineeringwithspringboot.contention.seats;

import java.util.List;

public sealed interface BlockResult {

    record Booked(List<String> seats) implements BlockResult {
    }

    record NoBlockAvailable() implements BlockResult {
    }
}
