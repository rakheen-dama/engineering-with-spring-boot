package com.engineeringwithspringboot.showcase.uber.matching.search;

/** Another service refused what was asked, for a reason that isn't part of the contract. Asking again is of no use:
 * a step that fails with it isn't tried again. */
public class OurMistake extends RuntimeException {

    public OurMistake(String who, String why) {
        super(who + " refused: " + why, null, false, false);
    }
}
