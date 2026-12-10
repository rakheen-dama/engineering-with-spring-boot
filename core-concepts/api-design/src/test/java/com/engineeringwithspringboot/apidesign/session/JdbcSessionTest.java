package com.engineeringwithspringboot.apidesign.session;

import com.engineeringwithspringboot.apidesign.support.Api;

class JdbcSessionTest extends StatelessContractTest {

    @Override
    protected String[] login(Api where) {
        return cookieLogin(where, tokens, "jdbc");
    }
}
