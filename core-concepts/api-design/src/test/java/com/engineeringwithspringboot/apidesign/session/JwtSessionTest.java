package com.engineeringwithspringboot.apidesign.session;

import com.engineeringwithspringboot.apidesign.support.Api;

/** No session at all: the token is the session, checked by signature on every instance. */
class JwtSessionTest extends StatelessContractTest {

    @Override
    protected String[] login(Api where) {
        return tokens.bearer("alice");
    }
}
