package com.engineeringwithspringboot.dynamodb.attachments;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class SortInAppTest extends MostAttachedContractTest {

    @Override
    protected String strategy() {
        return "sort-in-app";
    }
}
