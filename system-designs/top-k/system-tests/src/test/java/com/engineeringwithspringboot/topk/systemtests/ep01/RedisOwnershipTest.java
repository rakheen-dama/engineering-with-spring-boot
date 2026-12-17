package com.engineeringwithspringboot.topk.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.topk.systemtests.support.Infra;
import io.lettuce.core.AclSetuserArgs;
import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.function.Consumer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Redis is shared by two services, each with its own ACL user (compose.yaml), and each may touch only its own keys.
 * That holds only if neither user can run what key patterns don't restrict: wiping every key, or rewriting the ACL.
 */
class RedisOwnershipTest {

    @ParameterizedTest(name = "{0}: no {1} keys, no FLUSHALL, no ACL or CONFIG changes")
    @CsvSource({"topk, approx:", "counter, topk:"})
    void aServiceUserStaysInsideItsOwnKeys(String user, String othersPrefix) {
        var client = RedisClient.create(RedisURI.builder(RedisURI.create(Infra.redisUri()))
                .withAuthentication(user, user.toCharArray()).build());
        try (var connection = client.connect()) {
            var redis = connection.sync();
            refused(redis, r -> r.set(othersPrefix + "probe", "1"));
            refused(redis, RedisCommands::flushall);
            refused(redis, r -> r.aclSetuser(user, AclSetuserArgs.Builder.keyPattern("*")));
            refused(redis, r -> r.configSet("maxmemory", "1mb"));
        } finally {
            client.shutdown();
        }
    }

    private static void refused(RedisCommands<String, String> redis, Consumer<RedisCommands<String, String>> command) {
        assertThatThrownBy(() -> command.accept(redis)).isInstanceOf(RedisCommandExecutionException.class)
                .hasMessageContaining("NOPERM");
    }
}
