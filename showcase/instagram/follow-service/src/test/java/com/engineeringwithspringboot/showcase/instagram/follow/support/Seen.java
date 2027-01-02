package com.engineeringwithspringboot.showcase.instagram.follow.support;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;

/** A client that a test looks over the shoulder of: it may count, hold, answer for it or fail. */
public final class Seen {

    public interface Call {
        Object go() throws Throwable;
    }

    public interface Watcher {
        Object call(String method, Object[] arguments, Call real) throws Throwable;
    }

    private Seen() {
    }

    public static <T> T client(Class<T> type, T real, Watcher watcher) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, arguments) ->
                watcher.call(method.getName(), arguments, () -> {
                    try {
                        return method.invoke(real, arguments);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                })));
    }
}
