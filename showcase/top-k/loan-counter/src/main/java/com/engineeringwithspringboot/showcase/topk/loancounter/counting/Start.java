package com.engineeringwithspringboot.showcase.topk.loancounter.counting;

/**
 * Where reading goes on, and what is missing before that place (contracts/counting.md, "Where to go on").
 *
 * @param gap null if nothing is missing
 */
public record Start(long goOnAt, Gap gap) {

    /** @param toOffset null if nobody can know */
    public record Gap(String reason, long fromOffset, Long toOffset) {
    }

    /**
     * @param stored null if nobody has begun to read the partition
     * @param end    asked for after {@code stored} was read, or somebody else's progress would look like a loss
     */
    public static Start of(Position stored, String topicId, long earliest, long end) {
        if (stored != null && !stored.topicId().equals(topicId)) {
            return new Start(earliest, new Gap("topic-recreated", stored.nextOffset(), null));
        }
        long position = stored == null ? 0 : stored.nextOffset();
        if (position < earliest) {
            return new Start(earliest, new Gap("records-expired", position, earliest));
        }
        if (position > end) {
            return new Start(end, new Gap("log-shorter", end, position));
        }
        return new Start(position, null);
    }
}
