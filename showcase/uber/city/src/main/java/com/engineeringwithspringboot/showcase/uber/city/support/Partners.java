package com.engineeringwithspringboot.showcase.uber.city.support;

import org.springframework.stereotype.Component;

/** Whether the two partners of Kerbline answer: the dispatcher's switches. After a start both do. */
@Component
public class Partners {

    private volatile boolean maps = true;
    private volatile boolean push = true;

    public boolean mapsAnswer() {
        return maps;
    }

    public void mapsAnswer(boolean answering) {
        maps = answering;
    }

    public boolean pushAnswers() {
        return push;
    }

    public void pushAnswers(boolean answering) {
        push = answering;
    }
}
