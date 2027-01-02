package com.engineeringwithspringboot.showcase.instagram.post.drafts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.engineeringwithspringboot.showcase.instagram.post.posts.Media;
import com.engineeringwithspringboot.showcase.instagram.post.posts.PostTable;
import com.engineeringwithspringboot.showcase.instagram.post.support.Api;
import com.engineeringwithspringboot.showcase.instagram.post.support.Contract;
import com.engineeringwithspringboot.showcase.instagram.post.support.Ids;
import com.engineeringwithspringboot.showcase.instagram.post.support.PostTest;
import com.engineeringwithspringboot.showcase.instagram.post.support.Refused;
import com.engineeringwithspringboot.showcase.instagram.post.support.Seen;
import com.engineeringwithspringboot.showcase.instagram.post.support.Together;
import java.time.Instant;
import java.time.InstantSource;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.CancellationReason;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItemsRequest;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;

/** New thing 1: a draft becomes one post, in the moment its media is ready, whatever is said twice, at once or not heard. */
class ReadyTest extends PostTest {

    @Autowired
    private PostTable table;
    @Autowired
    private InstantSource clock;

    @Test
    void readyTwiceIsOnePost() {
        var draft = ben.processing();
        isProblem(api.get(ben.id(), "/api/posts/" + draft), 404, "not-found");
        var before = Instant.now().minusMillis(1);

        var first = ben.ready(draft);
        Contract.fits("put", "/internal/drafts/{draftId}/ready", first);
        assertThat(first.body().required("created").asBoolean()).isTrue();
        var again = ben.ready(draft);
        assertThat(again.status()).isEqualTo(200);
        assertThat(again.body().required("created").asBoolean()).isFalse();
        assertThat(again.text("postId")).isEqualTo(first.text("postId"));

        assertThat(posts(ben)).containsExactly(first.text("postId"));
        assertThat(UUID.fromString(first.text("postId")).version()).isEqualTo(7);
        assertThat(Ids.timeOf(first.text("postId"))).as("the moment it was ready, not announced").isBetween(before, Instant.now());
        var posted = ben.get(draft);
        Contract.fits("get", "/api/drafts/{draftId}", posted);
        assertThat(posted.text("postId")).isEqualTo(first.text("postId"));
        assertThat(posted.body().at("/facts/1/key").asString()).isEqualTo("one-transaction");
        assertThat(row(draft)).containsKey("closed_at").doesNotContainKeys("open_status", "expires_at");      // kept for good
        isProblem(api.get(ben.id(), "/api/posts/" + draft), 404, "not-found");
    }

    @RepeatedTest(5)
    void readyAtTheSameMomentIsOnePost() {
        var draft = ben.processing();
        var answers = Together.run(8, i -> ben.ready(draft));
        assertThat(answers).extracting(Api.Reply::status).as("%s", answers).containsOnly(200);
        assertThat(new HashSet<>(answers.stream().map(answer -> answer.text("postId")).toList())).hasSize(1);
        assertThat(answers).filteredOn(answer -> answer.body().required("created").asBoolean()).hasSize(1);
        assertThat(posts(ben)).containsExactly(answers.getFirst().text("postId"));
    }

    @RepeatedTest(10)
    void readyAndRefusedAtOnce() {
        var draft = ben.processing();
        var answers = Together.run(2, i -> i == 0 ? ben.ready(draft) : ben.refused(draft, "damaged"));
        var ready = answers.get(0);
        var refused = answers.get(1);
        if (ready.status() == 200) {
            isProblem(refused, 409, "draft-closed");
            assertThat(refused.text("draftStatus")).isEqualTo("posted");
            assertThat(status(draft)).isEqualTo("posted");
            assertThat(posts(ben)).containsExactly(ready.text("postId"));
        } else {
            isProblem(ready, 409, "draft-closed");
            assertThat(ready.text("draftStatus")).isEqualTo("refused");
            assertThat(refused.status()).isEqualTo(200);
            assertThat(status(draft)).isEqualTo("refused");
            assertThat(posts(ben)).isEmpty();
        }
    }

    /** It went through, and nobody heard: the same request again finds out. */
    @Test
    void theAnswerGotLost() {
        var draft = ben.processing();
        var deaf = posting(real -> {
            real.go();
            throw SdkClientException.create("connection reset");
        }, new ArrayList<>());
        assertThat(catchThrowable(() -> deaf.ready(draft, media()))).isInstanceOf(SdkClientException.class);
        var again = ben.ready(draft);
        assertThat(again.body().required("created").asBoolean()).isFalse();
        assertThat(posts(ben)).containsExactly(again.text("postId"));
    }

    @Test
    void anotherTransactionIsInTheWay() {
        var draft = ben.processing();
        var tried = new ArrayList<String>();
        var patient = posting(real -> {
            if (tried.size() < 3) {
                throw conflict();
            }
            return real.go();
        }, tried);
        assertThat(patient.ready(draft, media()).created()).isTrue();
        assertThat(new HashSet<>(tried)).as("an id of its own for each try").hasSize(3);
        assertThat(posts(ben)).containsExactly(tried.getLast());

        var other = ben.processing();
        tried.clear();
        var unlucky = posting(real -> {
            throw conflict();
        }, tried);
        assertThat(catchThrowable(() -> unlucky.ready(other, media()))).isInstanceOfSatisfying(Refused.class,
                busy -> assertThat(busy.code()).isEqualTo(Refused.Code.BUSY));
        assertThat(tried).hasSize(5);
        assertThat(status(other)).isEqualTo("processing");
    }

    @Test
    void whatTheContractDoesNotKnowIsRefused() {
        var draft = ben.processing();
        var good = Contract.example("ready-photo");
        isInvalid(put(draft, good.replace("\"320.webp\"", "\"../../uploads/x\"")), "media.pictures[0].webp");
        isInvalid(put(draft, good.replace("data:image/webp", "data:text/html")), "media.preview");
        isInvalid(put(draft, good.replace("\"media\"", "\"postId\": \"x\", \"media\"")), "postId");
        isInvalid(put(draft, "{}"), "media");
        assertThat(status(draft)).isEqualTo("processing");
        assertThat(ben.ready(draft, "ready-video").status()).isEqualTo(200);
    }

    private Api.Reply put(String draft, String body) {
        return api.send("PUT", PROCESSING, null, "/internal/drafts/" + draft + "/ready", body);
    }

    private interface Writes {
        Object write(Seen.Call real) throws Throwable;
    }

    /** {@code tried}: the post ids it came up with. */
    private DraftToPost posting(Writes writes, List<String> tried) {
        var client = Seen.client(DynamoDbClient.class, dynamoDb, (method, arguments, real) -> {
            if (!method.equals("transactWriteItems")) {
                return real.go();
            }
            @SuppressWarnings("unchecked")
            var request = TransactWriteItemsRequest.builder().applyMutation((Consumer<TransactWriteItemsRequest.Builder>) arguments[0]).build();
            tried.add(request.transactItems().get(1).put().item().get("post_id").s());
            return writes.write(real);
        });
        return new DraftToPost(client, new DraftTable(client, clock), table, clock);
    }

    private static TransactionCanceledException conflict() {
        return TransactionCanceledException.builder().statusCode(400).cancellationReasons(CancellationReason.builder().code("TransactionConflict").build(),
                CancellationReason.builder().code("None").build()).build();
    }

    private static Media media() {
        return Api.JSON.treeToValue(Api.JSON.readTree(Contract.example("ready-photo")).required("media"), Media.class);
    }
}
