package com.engineeringwithspringboot.showcase.topk.desks.handingin;

import java.time.Instant;

/** What a desk makes of Dueslip's answer to a request (contracts/stand-in.md, "Lending"). */
sealed interface Answer {

    /** 202. */
    record Accepted(Instant at) implements Answer {
    }

    /** Never to be sent again as it is. */
    record Refused(String why) implements Answer {
    }

    /** Anything else, or nothing: it may count already or not, so the same request goes again. */
    record Unknown(String why) implements Answer {
    }
}
