package com.engineeringwithspringboot.showcase.instagram.feed.support;

/** Something this service needs didn't answer, or can't now. Asking again later is right. Who noticed has said so in the log. */
public class Away extends RuntimeException {

    private final String who;

    public Away(String who) {
        super(who + " didn't answer", null, false, false);
        this.who = who;
    }

    public String who() {
        return who;
    }
}
