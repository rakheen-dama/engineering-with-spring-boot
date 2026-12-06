package com.engineeringwithspringboot.scalingreads.denormalized;

import com.engineeringwithspringboot.scalingreads.FreshnessContractTest;
import org.junit.jupiter.api.BeforeEach;

class DenormalizedLiveStrategyTest extends FreshnessContractTest {

    @Override
    protected String strategy() {
        return "denormalized";
    }

    @Override
    protected boolean expectsDescription() {
        return false;
    }

    @BeforeEach
    void populateSummary() {
        strategy(strategy()).onProductUpdated(productId);
    }
}
