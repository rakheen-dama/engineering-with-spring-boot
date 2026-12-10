package com.engineeringwithspringboot.cdc.profiles;

import com.engineeringwithspringboot.cdc.Change;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * ❌ Watch the profiles table and delete the cache key when a row changes. It works, eventually: a connector,
 * a topic and a consumer later. Meanwhile the user who just saved their new name reloads the page and sees the
 * old one. And all that machinery rediscovers what the writer knew already: which key it just made stale.
 */
@Component("cdc-invalidate")
class CdcInvalidate extends ProfileCache {

    private final ObjectProvider<InvalidationHook> hook;

    CdcInvalidate(Profiles profiles, StringRedisTemplate redis, ObjectProvider<InvalidationHook> hook) {
        super(profiles, redis);
        this.hook = hook;
    }

    @Override
    public String name() {
        return "cdc-invalidate";
    }

    @Override
    public void rename(long id, String displayName) {
        profiles.rename(id, displayName);            // the cache will hear about it from Debezium
    }

    @KafkaListener(id = "profiles-cdc-invalidate", groupId = "profiles-cdc-invalidate", topics = "shop.public.profiles")
    void on(ConsumerRecord<String, String> record) {
        if (record.value() == null) return;
        long id = Change.parse(record.value()).row().path("id").asLong();
        hook.ifAvailable(h -> h.beforeInvalidate(id));
        redis.delete(key(id));
    }
}
