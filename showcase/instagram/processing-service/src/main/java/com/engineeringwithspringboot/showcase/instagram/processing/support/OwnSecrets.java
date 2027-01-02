package com.engineeringwithspringboot.showcase.instagram.processing.support;

import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;

/**
 * Keeps this process's environment and memory to itself. ffmpeg runs as the same user, and to that user both are files below
 * {@code /proc}: a stranger's file that got the better of ffmpeg could send our keys wherever it can reach. A process that isn't
 * "dumpable" shows them to nobody but root (Linux: prctl(2), proc(5)). What it starts is an ordinary process again.
 */
public final class OwnSecrets {

    private static final int PR_SET_DUMPABLE = 4;

    private OwnSecrets() {
    }

    /** Before anything else is started. Only Linux has this; elsewhere it does nothing. */
    @SuppressWarnings("restricted")                       // the image allows native calls (Dockerfile)
    public static void keep() {
        var linker = Linker.nativeLinker();
        var prctl = linker.defaultLookup().find("prctl");
        if (prctl.isEmpty()) {
            return;
        }
        int failed;
        try {
            failed = (int) linker.downcallHandle(prctl.get(), FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_LONG),
                    Linker.Option.firstVariadicArg(1)).invokeExact(PR_SET_DUMPABLE, 0L, 0L, 0L, 0L);
        } catch (Throwable e) {
            throw new IllegalStateException("can't keep our secrets from the processes we start", e);
        }
        if (failed != 0) {
            throw new IllegalStateException("can't keep our secrets from the processes we start");
        }
    }
}
