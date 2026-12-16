package com.engineeringwithspringboot.paymentsystem.systemtests.ep02;

import com.engineeringwithspringboot.paymentsystem.systemtests.support.Api;
import org.junit.jupiter.api.Tag;

/** ❌ The secret key in every request: whoever has seen one request can send any request, any time. */
@Tag("known-broken")
class ApiKeyTest extends AuthContract {

    @Override
    protected String option() {
        return "api-key";
    }

    @Override
    protected Api.Auth auth() {
        return Api.Auth.API_KEY;
    }
}
