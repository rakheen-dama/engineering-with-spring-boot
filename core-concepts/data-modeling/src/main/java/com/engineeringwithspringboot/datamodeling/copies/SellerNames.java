package com.engineeringwithspringboot.datamodeling.copies;

import java.util.List;

/** Episode 4: listing cards that show the seller's name, with the name copied into each listing or stored once. */
public interface SellerNames {

    long createSeller(String name);

    long createListing(long sellerId, String title);

    /** An unknown seller is {@link com.engineeringwithspringboot.datamodeling.web.NotFound}. */
    void rename(long sellerId, String name);

    List<Card> cards(long sellerId);

    String schema();

    record Card(long id, String title, String sellerName) {
    }
}
