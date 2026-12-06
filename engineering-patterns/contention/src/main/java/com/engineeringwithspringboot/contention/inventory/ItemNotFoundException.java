package com.engineeringwithspringboot.contention.inventory;

import com.engineeringwithspringboot.contention.NotFoundException;

public class ItemNotFoundException extends NotFoundException {

    public ItemNotFoundException(long itemId) {
        super("Inventory item %d not found".formatted(itemId));
    }
}
