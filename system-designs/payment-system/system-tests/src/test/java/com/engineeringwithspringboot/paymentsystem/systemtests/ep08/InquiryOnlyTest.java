package com.engineeringwithspringboot.paymentsystem.systemtests.ep08;

import org.junit.jupiter.api.Tag;

/**
 * ❌ Only {@code unknown} transactions get an inquiry. A crash leaves one {@code pending}, which nothing ever asks
 * about: the customer was charged and the order stays "processing".
 */
@Tag("known-broken")
class InquiryOnlyTest extends SettlementContract {

    @Override
    protected String option() {
        return "inquiry-only";
    }
}
