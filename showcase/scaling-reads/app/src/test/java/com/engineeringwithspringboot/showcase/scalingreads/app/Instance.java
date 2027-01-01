package com.engineeringwithspringboot.showcase.scalingreads.app;

import static org.awaitility.Awaitility.await;

import com.engineeringwithspringboot.showcase.scalingreads.app.pages.HeldCopies;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.ProductPages;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.Reading;
import com.engineeringwithspringboot.showcase.scalingreads.app.pages.RedisGate;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/** One running app. Two of them on the same stores are what a load balancer has behind it. */
public final class Instance implements AutoCloseable {

    public final ConfigurableApplicationContext context;
    public final HeldCopies copies;
    public final RedisGate gate;
    private final ProductPages pages;

    private Instance(ConfigurableApplicationContext context) {
        this.context = context;
        this.copies = context.getBean(HeldCopies.class);
        this.gate = context.getBean(RedisGate.class);
        this.pages = context.getBean(ProductPages.class);
    }

    public static Instance start(Stores stores, String name, Map<String, Object> more, Class<?>... parts) {
        var properties = new LinkedHashMap<>(stores.properties());
        properties.put("INSTANCE_NAME", name);
        properties.putAll(more);
        var instance = new Instance(new SpringApplicationBuilder(ThistlewickApplication.class, HeldCopies.class).sources(parts)
                .run(properties.entrySet().stream().map(p -> "--" + p.getKey() + "=" + p.getValue()).toArray(String[]::new)));
        instance.awaitCache();
        return instance;
    }

    public static Instance start(Stores stores, String name) {
        return start(stores, name, Map.of());
    }

    public Instance awaitCache() {
        await("the cache of this instance to open").atMost(Duration.ofSeconds(10)).until(gate::isOpen);
        return this;
    }

    public Reading read(long product) {
        return pages.read(product);
    }

    /** Products this instance is rebuilding right now. */
    public int rebuilding() {
        return (int) context.getBean(MeterRegistry.class).get("thistlewick.pages.rebuilding").gauge().value();
    }

    public Shop shop() {
        return new Shop(context);
    }

    @Override
    public void close() {
        copies.letGo();
        context.close();
    }

    public static BigDecimal price(String price) {
        return new BigDecimal(price);
    }
}
