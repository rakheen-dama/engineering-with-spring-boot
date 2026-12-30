package com.engineeringwithspringboot.showcase.uber.matching.outside;

/** Another service didn't answer, or said that it can't now. Whether it did what was asked isn't known; asking again is right. */
public class NoAnswer extends RuntimeException {

    NoAnswer(String who, Exception why) {
        super(who + " didn't answer (" + why.getClass().getSimpleName() + ")", null, false, false);
    }
}
