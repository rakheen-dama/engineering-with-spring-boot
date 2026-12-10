package com.engineeringwithspringboot.datamodeling.indexes;

import org.springframework.stereotype.Component;

/** ✅ An index on (seller_id, created_at DESC): the seller's rows in page order. Postgres reads 20 entries and stops. */
@Component("seller-id-created-at")
class SellerIdCreatedAtIndex implements ShopPage {

    @Override
    public String schema() {
        return "seller_id_created_at";
    }
}
