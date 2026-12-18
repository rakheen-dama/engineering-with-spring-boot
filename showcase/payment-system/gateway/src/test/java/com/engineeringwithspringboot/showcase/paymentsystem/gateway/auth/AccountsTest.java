package com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth;

import static com.engineeringwithspringboot.showcase.paymentsystem.gateway.GatewayProperties.User.Role.MERCHANT;
import static com.engineeringwithspringboot.showcase.paymentsystem.gateway.GatewayProperties.User.Role.OPERATOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.paymentsystem.gateway.GatewayProperties;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.GatewayProperties.User;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AccountsTest {

    private static final User DEMO = new User("demo", "right", MERCHANT, "m_demo", "Demo Mugs");

    @Test
    void anIncompleteAccountStopsTheStartWithoutShowingItsPassword() {
        for (var wrong : List.of(new User("demo", "", MERCHANT, "m_demo", "Demo"),
                new User("", "secret", MERCHANT, "m_demo", "Demo"), new User("demo", "secret", null, "m_demo", "Demo"),
                new User("demo", "secret", MERCHANT, "", ""), new User("operator", "secret", OPERATOR, "m_demo", ""),
                DEMO)) {
            assertThatThrownBy(() -> accounts(DEMO, wrong)).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("gateway.users").message().doesNotContain("secret", "right");
        }
    }

    @Test
    void onlyTheRightPasswordOfAnExistingAccountSignsIn() {
        var accounts = accounts(DEMO);

        assertThat(accounts.check("demo", "right")).contains(DEMO);
        assertThat(accounts.check("demo", "wrong")).isEmpty();
        assertThat(accounts.check("Demo", "right")).isEmpty();
        assertThat(accounts.check("nobody", "right")).isEmpty();
    }

    private static Accounts accounts(User... users) {
        return new Accounts(new GatewayProperties(Map.of(), null, null, List.of(users), "", "", "", ""));
    }
}
