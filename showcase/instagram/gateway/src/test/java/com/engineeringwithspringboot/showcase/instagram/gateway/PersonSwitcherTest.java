package com.engineeringwithspringboot.showcase.instagram.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.showcase.instagram.gateway.support.Refused;
import com.engineeringwithspringboot.showcase.instagram.gateway.support.Refused.Code;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** Who is calling (contracts/README.md, "Who is calling"). */
class PersonSwitcherTest {

    private final PersonSwitcher on = switcher(true);

    @Test
    void oneOfTheFive() {
        assertThat(on.caller(asking("the-gallery"), Access.PERSON)).contains("the-gallery");
        assertThat(on.caller(asking("ana"), Access.OPEN)).as("where nobody is needed, nobody is asked").isEmpty();
    }

    @Test
    void nobody() {
        refused(on, Code.NOT_SIGNED_IN);
        refused(on, Code.NOT_SIGNED_IN, "ana", "ben");
        refused(on, Code.NOT_SIGNED_IN, "Ana");
        refused(on, Code.PERSON_UNKNOWN, "fan-01");
    }

    @Test
    void offEverybodyIsNobody() {
        refused(switcher(false), Code.NOT_SIGNED_IN, "ana");
    }

    private static void refused(PersonSwitcher switcher, Code code, String... people) {
        assertThatThrownBy(() -> switcher.caller(asking(people), Access.PERSON))
                .isInstanceOfSatisfying(Refused.class, e -> assertThat(e.code()).isEqualTo(code));
    }

    private static PersonSwitcher switcher(boolean on) {
        return new PersonSwitcher(new GatewayProperties(Map.of(), Map.of(), on, null, null, null, null, null, null, null));
    }

    private static MockHttpServletRequest asking(String... people) {
        var request = new MockHttpServletRequest("GET", "/api/feed");
        for (var person : people) {
            request.addHeader(PersonSwitcher.HEADER, person);
        }
        return request;
    }
}
