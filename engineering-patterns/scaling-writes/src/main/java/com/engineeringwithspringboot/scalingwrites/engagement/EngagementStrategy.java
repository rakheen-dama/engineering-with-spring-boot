package com.engineeringwithspringboot.scalingwrites.engagement;

/**
 * One way of recording likes and views on a post. Every implementation is a Spring bean named
 * by its URL key, e.g. {@code @Component("naive")}, and selected with {@code ?strategy=naive}.
 *
 * <p>The read methods are part of the contract because some strategies change where a count
 * lives (a separate table, several slot rows): whoever writes a count decides how to read it.
 */
public interface EngagementStrategy {

    /** Records one like. Throws {@link OverloadedException} if the strategy refuses it. */
    WriteResult like(long postId);

    /** Records one view. A strategy may drop it under load and say so with {@link WriteResult#SHED}. */
    WriteResult view(long postId);

    long likes(long postId);

    long views(long postId);
}
