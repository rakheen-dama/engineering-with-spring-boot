package com.engineeringwithspringboot.datamodeling.indexes;

class SellerIdCreatedAtIndexTest extends ShopPageContractTest {

    @Override
    protected String strategy() {
        return "seller-id-created-at";
    }
}
