package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import static com.engineeringwithspringboot.showcase.instagram.post.stores.Schema.POSTS;

import com.engineeringwithspringboot.showcase.instagram.post.posts.Media;
import com.engineeringwithspringboot.showcase.instagram.post.posts.PostTable;
import com.engineeringwithspringboot.showcase.instagram.post.stores.Conflicts;
import com.engineeringwithspringboot.showcase.instagram.post.support.Ids;
import com.engineeringwithspringboot.showcase.instagram.post.support.Refused;
import com.engineeringwithspringboot.showcase.instagram.post.support.Refused.Code;
import java.time.InstantSource;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.Put;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;

/**
 * <b>The only place where a post comes into being:</b> one transaction closes the draft and writes the post, both or neither
 * (contracts/drafts.md, "Ready"). Its record in the table's stream is what sends it to the followers, so nothing is left to do here.
 */
@Component
class DraftToPost {

    /** {@code created}: by this request. */
    record Posted(String postId, boolean created) {
    }

    private static final String CONDITION = "ConditionalCheckFailed";
    /** Somebody else's write at the same moment, or too many at once. */
    private static final Set<String> NOT_NOW = Set.of("TransactionConflict", "ThrottlingError", "ProvisionedThroughputExceeded");

    private final DynamoDbClient dynamoDb;
    private final DraftTable drafts;
    private final PostTable posts;
    private final InstantSource clock;

    DraftToPost(DynamoDbClient dynamoDb, DraftTable drafts, PostTable posts, InstantSource clock) {
        this.dynamoDb = dynamoDb;
        this.drafts = drafts;
        this.posts = posts;
        this.clock = clock;
    }

    Posted ready(String id, Media media) {
        var draft = find(id);
        if (draft.status() == Status.PROCESSING) {
            var postId = Conflicts.again(() -> write(draft, media));
            if (postId.isPresent()) {
                return new Posted(postId.get(), true);
            }
            return standing(find(id));
        }
        return standing(draft);
    }

    /** What to say about a draft that isn't this request's to close. Posted: that is also how an answer that got lost is heard again. */
    private static Posted standing(Draft draft) {
        if (draft.status() == Status.POSTED) {
            return new Posted(draft.postId(), false);
        }
        throw Runs.no(draft);
    }

    /** The post's id, made now: it is the post's place in every feed. Empty inside: the draft isn't being processed any more. Empty: again. */
    private Optional<Optional<String>> write(Draft draft, Media media) {
        var postId = Ids.timed(clock.instant());
        try {
            dynamoDb.transactWriteItems(b -> b.transactItems(
                    TransactWriteItem.builder().update(drafts.posted(draft.id(), postId)).build(),
                    TransactWriteItem.builder().put(Put.builder().tableName(POSTS)
                            .item(posts.row(postId, draft.owner(), draft.caption(), draft.kind(), media, draft.id()))
                            .conditionExpression("attribute_not_exists(post_id)").build()).build()));
            return Optional.of(Optional.of(postId));
        } catch (TransactionCanceledException e) {
            var reasons = e.cancellationReasons();
            if (CONDITION.equals(reasons.getFirst().code())) {
                return Optional.of(Optional.empty());
            }
            if (CONDITION.equals(reasons.getLast().code()) || reasons.stream().anyMatch(reason -> NOT_NOW.contains(reason.code()))) {
                return Optional.empty();
            }
            throw e;
        }
    }

    private Draft find(String id) {
        return drafts.find(id).orElseThrow(() -> new Refused(Code.NOT_FOUND));
    }
}
