package com.engineeringwithspringboot.datamodeling.indexes;

import org.springframework.stereotype.Component;

/** ❌ An index on seller_id. Postgres finds the seller's 2,000 rows quickly, then has to read and sort all of them to return 20. */
@Component("seller-id")
class SellerIdIndex implements ShopPage {

    @Override
    public String schema() {
        return "seller_id";
    }
}
