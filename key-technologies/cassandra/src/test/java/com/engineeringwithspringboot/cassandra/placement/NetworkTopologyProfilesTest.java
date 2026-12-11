package com.engineeringwithspringboot.cassandra.placement;

class NetworkTopologyProfilesTest extends ProfilesContractTest {

    @Override
    protected String strategy() {
        return "network-topology";
    }
}
