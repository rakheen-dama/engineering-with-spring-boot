package com.engineeringwithspringboot.consistenthashing.hotkeys;

import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code ewsb.hot}: the keys known to be hot (found by watching traffic, in a real system), how many copies
 * {@code hot-replicas} keeps of each, and how many sub-keys {@code hot-salted} splits each into.
 */
@ConfigurationProperties("ewsb.hot")
public record HotSettings(Set<String> keys, int copies, int salts) {

    public boolean isHot(String key) {
        return keys.contains(key);
    }
}
