package com.engineeringwithspringboot.apidesign.inventory;

class GrpcInternalTest extends InternalCallContractTest {

    @Override
    protected String strategy() {
        return "grpc";
    }
}
