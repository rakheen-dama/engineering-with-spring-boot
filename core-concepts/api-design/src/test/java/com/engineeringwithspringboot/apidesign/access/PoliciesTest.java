package com.engineeringwithspringboot.apidesign.access;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** Without the demo knob, {@code ?access=} is ignored: the client cannot pick a weaker policy. */
class PoliciesTest {

    final AccessPolicy weak = new AuthenticatedOnly();
    final AccessPolicy strict = new RoleAndOwner();
    final Map<String, AccessPolicy> beans = Map.of("authenticated-only", weak, "role-and-owner", strict);

    @Test
    void theClientCannotChooseWithoutTheDemoKnob() {
        assertThat(new Policies(beans, false).named("authenticated-only")).isSameAs(strict);
    }

    @Test
    void theDemoKnobLetsTestsCompare() {
        assertThat(new Policies(beans, true).named("authenticated-only")).isSameAs(weak);
        assertThat(new Policies(beans, true).named(null)).isSameAs(strict);
    }
}
