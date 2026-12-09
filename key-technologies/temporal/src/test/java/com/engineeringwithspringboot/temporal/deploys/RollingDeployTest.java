package com.engineeringwithspringboot.temporal.deploys;

import org.junit.jupiter.api.Tag;

@Tag("known-broken")
class RollingDeployTest extends DeployContractTest {

    @Override
    String strategy() {
        return "rolling-deploy";
    }
}
