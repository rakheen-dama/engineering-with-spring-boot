package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import static com.engineeringwithspringboot.showcase.instagram.post.drafts.Status.DISCARDED;
import static com.engineeringwithspringboot.showcase.instagram.post.drafts.Status.FINISHING;
import static com.engineeringwithspringboot.showcase.instagram.post.drafts.Status.OPENING;
import static com.engineeringwithspringboot.showcase.instagram.post.drafts.Status.POSTED;
import static com.engineeringwithspringboot.showcase.instagram.post.drafts.Status.PROCESSING;
import static com.engineeringwithspringboot.showcase.instagram.post.drafts.Status.REFUSED;
import static com.engineeringwithspringboot.showcase.instagram.post.drafts.Status.UPLOADED;
import static com.engineeringwithspringboot.showcase.instagram.post.drafts.Status.UPLOADING;
import static com.engineeringwithspringboot.showcase.instagram.post.stores.Schema.BY_OPEN;
import static com.engineeringwithspringboot.showcase.instagram.post.stores.Schema.BY_OWNER;
import static com.engineeringwithspringboot.showcase.instagram.post.stores.Schema.DRAFTS;

import com.engineeringwithspringboot.showcase.instagram.post.posts.Kind;
import com.engineeringwithspringboot.showcase.instagram.post.stores.Conflicts;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;
import software.amazon.awssdk.services.dynamodb.model.Update;

/**
 * The table {@code drafts}, and every move a draft can make but the one to {@code posted} ({@link DraftToPost}). <b>A move has a condition
 * on the status it starts from</b>, so of two at the same moment one is made, and the other gets an empty answer and looks how things
 * stand (contracts/drafts.md, "Who may move it").
 */
@Component
class DraftTable {

    static final Duration KEPT = Duration.ofDays(30);

    /** Where a list of one status goes on: after this row of the index. */
    record Position(long changedAt, String draftId) {
    }

    private final DynamoDbClient dynamoDb;
    private final InstantSource clock;

    DraftTable(DynamoDbClient dynamoDb, InstantSource clock) {
        this.dynamoDb = dynamoDb;
        this.clock = clock;
    }

    /** As it is this moment. */
    Optional<Draft> find(String id) {
        var row = dynamoDb.getItem(b -> b.tableName(DRAFTS).key(key(id)).consistentRead(true)).item();
        return row.isEmpty() ? Optional.empty() : Optional.of(draft(row));
    }

    /** False: there is a draft with this id. */
    boolean announce(String id, String owner, Kind kind, String caption, long sizeBytes, String fingerprint) {
        var now = number(clock.millis());
        var row = new HashMap<>(Map.of("draft_id", text(id), "owner_id", text(owner), "draft_status", text(OPENING.key()),
                "open_status", text(OPENING.key()), "kind", text(kind.key()), "caption", text(caption), "size_bytes", number(sizeBytes),
                "fingerprint", text(fingerprint), "created_at", now, "changed_at", now));
        row.put("version", number(1));
        row.put("runs", number(0));
        return Conflicts.again(() -> {
            try {
                dynamoDb.putItem(b -> b.tableName(DRAFTS).item(row).conditionExpression("attribute_not_exists(draft_id)"));
                return Optional.of(true);
            } catch (ConditionalCheckFailedException e) {
                return Optional.of(false);
            }
        });
    }

    Optional<Draft> opened(String id, String uploadId) {
        return write(id, moved(UPLOADING).set("upload_id", text(uploadId)).from(OPENING));
    }

    /** A sign of life of who uploads. */
    Optional<Draft> touch(String id) {
        return write(id, new Change().set("changed_at", number(clock.millis())).from(UPLOADING));
    }

    /** One that was reported before counts once. */
    Optional<Draft> report(String id, int part) {
        return write(id, new Change().set("changed_at", number(clock.millis()))
                .add("version", number(1)).add("parts_reported", AttributeValue.fromNs(List.of(Integer.toString(part)))).from(UPLOADING));
    }

    Optional<Draft> finishing(String id) {
        return write(id, moved(FINISHING).from(UPLOADING));
    }

    Optional<Draft> uploaded(String id) {
        return write(id, moved(UPLOADED).set("uploaded_at", number(clock.millis())).from(FINISHING));
    }

    /** Empty also if this run was told yes before, whichever was since. */
    Optional<Draft> start(String id, String run) {
        return write(id, moved(PROCESSING).setIfNone("uploaded_at", number(clock.millis())).add("runs", number(1))
                .add("run_ids", AttributeValue.fromSs(List.of(run))).from(FINISHING, UPLOADED, PROCESSING).without("run_ids", text(run)));
    }

    Optional<Draft> refuse(String id, String reason, String text) {
        return write(id, refused(reason, text).from(PROCESSING));
    }

    Optional<Draft> giveUp(Draft asRead, String reason, String text) {
        return write(asRead.id(), refused(reason, text).from(FINISHING).unchangedSince(asRead));
    }

    Optional<Draft> discard(String id) {
        return write(id, moved(DISCARDED).set("closed_at", number(clock.millis())).from(UPLOADING, REFUSED));
    }

    Optional<Draft> abandon(Draft asRead) {
        return write(asRead.id(), moved(DISCARDED).set("closed_at", number(clock.millis())).from(UPLOADING).unchangedSince(asRead));
    }

    /** A discarded draft's parts are gone from storage: nobody has to look after it any more. */
    void partsAreGone(String id) {
        write(id, new Change().set("expires_at", expiry()).remove("open_status").from(DISCARDED));
    }

    void neverOpened(Draft asRead) {
        try {
            dynamoDb.deleteItem(b -> b.tableName(DRAFTS).key(key(asRead.id()))
                    .conditionExpression("draft_status = :opening AND changed_at = :as_read")
                    .expressionAttributeValues(Map.of(":opening", text(OPENING.key()), ":as_read", number(asRead.changedAt().toEpochMilli()))));
        } catch (ConditionalCheckFailedException e) {
            // it was opened after all
        }
    }

    /**
     * The draft's half of {@link DraftToPost}'s transaction. It is kept for good: without it the same person and key would make this draft
     * again, and write over the post's pictures.
     */
    Update posted(String id, String postId) {
        return closed(POSTED).set("post_id", text(postId)).from(PROCESSING).transactional(id);
    }

    /**
     * What this person is shown, newest first, from the index, which may be a moment behind. DynamoDB leaves out the rest while it reads, so
     * nothing is hidden behind it, however much it is.
     */
    List<Draft> shown(String owner, Instant postedSince) {
        return lately(owner, "draft_status <> :opening AND draft_status <> :discarded AND (draft_status <> :posted OR closed_at > :posted_since)",
                Map.of(":opening", text(OPENING.key()), ":discarded", text(DISCARDED.key()), ":posted", text(POSTED.key()),
                        ":posted_since", number(postedSince.toEpochMilli()))).toList();
    }

    /** How many uploads this person has begun and not finished, {@code except} left out. From the index, too. */
    int unfinished(String owner, String except) {
        return (int) lately(owner, "draft_status IN (:opening, :uploading)",
                Map.of(":opening", text(OPENING.key()), ":uploading", text(UPLOADING.key())))
                .filter(draft -> !draft.id().equals(except)).count();
    }

    /** Announced too long ago to go on: {@link #lately} would soon not find it any more. */
    boolean isTooOld(Draft draft) {
        return draft.createdAt().isBefore(clock.instant().minus(KEPT));
    }

    /** Of two months: an upload takes one at most, and what was refused after it is kept for another. */
    private Stream<Draft> lately(String owner, String which, Map<String, AttributeValue> values) {
        var all = new HashMap<>(values);
        all.put(":owner", text(owner));
        all.put(":since", number(clock.instant().minus(KEPT.multipliedBy(2)).toEpochMilli()));
        return dynamoDb.queryPaginator(b -> b.tableName(DRAFTS).indexName(BY_OWNER).scanIndexForward(false)
                .keyConditionExpression("owner_id = :owner AND created_at > :since").filterExpression(which).expressionAttributeValues(all))
                .items().stream().map(DraftTable::draft);
    }

    /** Drafts of this status that have been as they are since before {@code before}, the longest first. From an index, too. */
    List<Draft> unchanged(Status status, Instant before, Position after, int limit) {
        return dynamoDb.queryPaginator(b -> b.tableName(DRAFTS).indexName(BY_OPEN)
                        .keyConditionExpression("open_status = :status AND changed_at < :before")
                        .expressionAttributeValues(Map.of(":status", text(status.key()), ":before", number(before.toEpochMilli())))
                        .exclusiveStartKey(after == null ? null : Map.of("open_status", text(status.key()),
                                "changed_at", number(after.changedAt()), "draft_id", text(after.draftId()))).limit(limit))
                .items().stream().limit(limit).map(DraftTable::draft).toList();
    }

    private Change moved(Status to) {
        return new Change().set("draft_status", text(to.key())).set("open_status", text(to.key())).set("changed_at", number(clock.millis()))
                .add("version", number(1));
    }

    private Change closed(Status to) {
        var now = number(clock.millis());
        return new Change().set("draft_status", text(to.key())).set("changed_at", now).set("closed_at", now)
                .add("version", number(1)).remove("open_status");
    }

    private Change refused(String reason, String text) {
        return closed(REFUSED).set("expires_at", expiry()).set("reason", text(reason)).set("refusal_text", text(text));
    }

    /** DynamoDB's TTL counts in seconds. */
    private AttributeValue expiry() {
        return number(clock.instant().plus(KEPT).getEpochSecond());
    }

    private Optional<Draft> write(String id, Change change) {
        return Conflicts.again(() -> {
            try {
                return Optional.of(Optional.of(draft(dynamoDb.updateItem(b -> b.tableName(DRAFTS).key(key(id))
                        .updateExpression(change.update()).conditionExpression(change.condition()).expressionAttributeValues(change.values)
                        .returnValues(ReturnValue.ALL_NEW)).attributes())));
            } catch (ConditionalCheckFailedException e) {
                return Optional.of(Optional.empty());
            }
        });
    }

    /** One update: what it writes, and on which condition. */
    private static final class Change {

        private final List<String> sets = new ArrayList<>();
        private final List<String> adds = new ArrayList<>();
        private final List<String> removes = new ArrayList<>();
        private final List<String> conditions = new ArrayList<>();
        private final Map<String, AttributeValue> values = new HashMap<>();

        Change set(String name, AttributeValue value) {
            sets.add(name + " = :" + name);
            values.put(":" + name, value);
            return this;
        }

        Change setIfNone(String name, AttributeValue value) {
            sets.add(name + " = if_not_exists(" + name + ", :" + name + ")");
            values.put(":" + name, value);
            return this;
        }

        Change add(String name, AttributeValue value) {
            adds.add(name + " :" + name);
            values.put(":" + name, value);
            return this;
        }

        Change remove(String name) {
            removes.add(name);
            return this;
        }

        Change from(Status... any) {
            var names = new ArrayList<String>();
            for (var status : any) {
                names.add(":from_" + status.key());
                values.put(":from_" + status.key(), text(status.key()));
            }
            return and("draft_status IN (" + String.join(", ", names) + ")");
        }

        Change unchangedSince(Draft asRead) {
            values.put(":as_read", number(asRead.changedAt().toEpochMilli()));
            return and("changed_at = :as_read");
        }

        Change without(String set, AttributeValue member) {
            values.put(":member", member);
            return and("NOT contains(" + set + ", :member)");
        }

        Change and(String condition) {
            conditions.add(condition);
            return this;
        }

        String update() {
            return clause("SET ", sets) + clause(" ADD ", adds) + clause(" REMOVE ", removes);
        }

        String condition() {
            return String.join(" AND ", conditions);
        }

        Update transactional(String id) {
            return Update.builder().tableName(DRAFTS).key(key(id)).updateExpression(update()).conditionExpression(condition())
                    .expressionAttributeValues(values).build();
        }

        private static String clause(String word, List<String> parts) {
            return parts.isEmpty() ? "" : word + String.join(", ", parts);
        }
    }

    private static Draft draft(Map<String, AttributeValue> row) {
        return new Draft(string(row, "draft_id"), string(row, "owner_id"), Status.of(string(row, "draft_status")), Kind.of(string(row, "kind")),
                string(row, "caption"), Long.parseLong(row.get("size_bytes").n()), string(row, "fingerprint"), string(row, "upload_id"),
                row.containsKey("parts_reported") ? row.get("parts_reported").ns().size() : 0,
                time(row, "created_at"), time(row, "changed_at"), time(row, "uploaded_at"), time(row, "closed_at"),
                Integer.parseInt(row.get("version").n()), Integer.parseInt(row.get("runs").n()),
                row.containsKey("run_ids") ? Set.copyOf(row.get("run_ids").ss()) : Set.of(), string(row, "reason"), string(row, "refusal_text"), string(row, "post_id"));
    }

    private static String string(Map<String, AttributeValue> row, String name) {
        return row.containsKey(name) ? row.get(name).s() : null;
    }

    private static Instant time(Map<String, AttributeValue> row, String name) {
        return row.containsKey(name) ? Instant.ofEpochMilli(Long.parseLong(row.get(name).n())) : null;
    }

    private static Map<String, AttributeValue> key(String id) {
        return Map.of("draft_id", text(id));
    }

    private static AttributeValue text(String text) {
        return AttributeValue.fromS(text);
    }

    private static AttributeValue number(long number) {
        return AttributeValue.fromN(Long.toString(number));
    }
}
