package com.engineeringwithspringboot.showcase.topk.loancounter.support;

import com.github.dockerjava.api.command.CreateContainerCmd;
import java.util.function.Consumer;

/** What every container of the tests gets. */
final class Containers {

    private Containers() {
    }

    /** For {@code withCreateContainerCmdModifier}: this much memory, and one CPU. */
    static Consumer<CreateContainerCmd> limits(int megabytes) {
        return cmd -> cmd.getHostConfig().withMemory(megabytes * 1024L * 1024L).withNanoCPUs(1_000_000_000L);
    }
}
