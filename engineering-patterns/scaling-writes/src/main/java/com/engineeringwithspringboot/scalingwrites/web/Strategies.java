package com.engineeringwithspringboot.scalingwrites.web;

import java.util.Map;

final class Strategies {

    static <T> T pick(Map<String, T> beans, String name) {
        var bean = beans.get(name);
        if (bean == null) throw new UnknownStrategyException(name, beans.keySet());
        return bean;
    }

    private Strategies() {
    }
}
