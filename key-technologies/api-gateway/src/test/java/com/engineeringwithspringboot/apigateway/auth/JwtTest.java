package com.engineeringwithspringboot.apigateway.auth;

class JwtTest extends AuthContractTest {

    @Override
    protected String strategy() {
        return "jwt";
    }
}
