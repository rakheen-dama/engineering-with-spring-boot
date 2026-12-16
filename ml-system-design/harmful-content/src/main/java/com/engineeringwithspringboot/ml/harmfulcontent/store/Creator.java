package com.engineeringwithspringboot.ml.harmfulcontent.store;

/** A creator as the store holds them. The graph embedding comes from the graph service (episode 6). */
public record Creator(String id, long followers, long createdAt, float[] graphEmbedding) {}
