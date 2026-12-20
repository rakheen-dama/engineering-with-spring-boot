package com.engineeringwithspringboot.newsfeed.systemtests.support;

import io.lettuce.core.AclSetuserArgs;
import io.lettuce.core.protocol.CommandType;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/** The three Redis nodes, as their own counters tell it ({@code INFO commandstats}). */
public final class CacheNodes {

    private static final Pattern MGET = Pattern.compile("cmdstat_mget:calls=(\\d+)");

    private CacheNodes() {
    }

    public static void resetCounts() {
        IntStream.range(0, 3).forEach(node -> Infra.redis(node).configResetstat());
    }

    /** Read commands each node got since {@link #resetCounts}. */
    public static int[] reads() {
        return IntStream.range(0, 3).map(node -> {
            var calls = MGET.matcher(Infra.redis(node).info("commandstats"));
            return calls.find() ? Integer.parseInt(calls.group(1)) : 0;
        }).toArray();
    }

    /** The nodes refuse to delete anything: an invalidation sent now is lost, as if it had never arrived. */
    public static void refuseDeletes(boolean refuse) {
        var rule = refuse ? AclSetuserArgs.Builder.removeCommand(CommandType.DEL)
                : AclSetuserArgs.Builder.addCommand(CommandType.DEL);
        IntStream.range(0, 3).forEach(node -> Infra.redis(node).aclSetuser("default", rule));
    }

    /** Runs {@code work} while one node hangs: it takes connections and answers nothing. */
    public static void whileOneHangs(Runnable work) {
        var node = Infra.REDIS.getFirst();
        node.getDockerClient().pauseContainerCmd(node.getContainerId()).exec();
        try {
            work.run();
        } finally {
            node.getDockerClient().unpauseContainerCmd(node.getContainerId()).exec();
        }
    }
}
