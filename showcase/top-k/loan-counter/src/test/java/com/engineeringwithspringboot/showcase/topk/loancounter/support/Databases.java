package com.engineeringwithspringboot.showcase.topk.loancounter.support;

import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.topk.loancounter.shards.CannotCount;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.ShardNotReady;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.ShardPreparation;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shards;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.InstantSource;
import java.util.List;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** {@link Shards} without the service around them, started as the service starts them. */
public final class Databases {

    private Databases() {
    }

    /** New ones, ready. */
    public static Shards fresh(int count, InstantSource clock) {
        return open(Settings.of(Postgres.newShards(count)), clock);
    }

    /** Until all are ready: on a busy laptop a connection can take longer than the 2 s of the first try. */
    public static Shards open(Settings settings, InstantSource clock, ShardPreparation... preparations) {
        var shards = notStarted(settings, clock, preparations);
        try {
            shards.start();
            awaitReady(shards);
            return shards;
        } catch (RuntimeException e) {
            shards.destroy();
            throw e;
        }
    }

    /** @throws CannotCount if they never will be */
    public static void awaitReady(Shards shards) {
        await("the shards").atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(10)).until(() -> {
            try {
                return shards.refusal() != null || !shards.all().isEmpty();
            } catch (ShardNotReady e) {
                return false;
            }
        });
        if (shards.refusal() != null) {
            throw new CannotCount(shards.refusal());
        }
    }

    public static Shards notStarted(Settings settings, InstantSource clock, ShardPreparation... preparations) {
        var beans = new StaticListableBeanFactory();
        for (var preparation : List.of(preparations)) {
            beans.addBean(preparation.toString(), preparation);
        }
        var properties = settings.properties();
        return new Shards(properties, new NetworkTime(properties.timeZone()), clock, new SimpleMeterRegistry(),
                beans.getBeanProvider(ShardPreparation.class));
    }
}
