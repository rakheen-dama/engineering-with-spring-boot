package com.engineeringwithspringboot.redis.cluster;

/**
 * Episode 10b: one product is suddenly everyone's favourite. Every key lives on exactly one node, so every
 * read of that key goes to the same node, however many nodes the cluster has.
 */
public interface ProductReads {

    void save(String id, String json);

    String read(String id);
}
