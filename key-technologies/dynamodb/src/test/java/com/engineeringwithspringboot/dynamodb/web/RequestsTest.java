package com.engineeringwithspringboot.dynamodb.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.dynamodb.DynamoDbIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** What the endpoints answer for input that names nothing, or that DynamoDB would store as something else. */
@DynamoDbIntegrationTest
class RequestsTest {

    @Autowired MockMvcTester mvc;

    String fresh(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    @Test
    void kBelowOneIsRefused() {
        for (var strategy : new String[] {"lsi", "sort-in-app"}) {
            assertThat(mvc.get().uri("/chats/c1/most-attached?strategy={s}&k=0", strategy)).hasStatus(HttpStatus.BAD_REQUEST);
            assertThat(mvc.get().uri("/chats/c1/most-attached?strategy={s}&k=-1", strategy)).hasStatus(HttpStatus.BAD_REQUEST);
        }
    }

    @Test
    void aNegativeAttachmentCountIsRefused() {
        assertThat(mvc.post().uri("/chats/{c}/messages", fresh("chat")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"userId\":\"ana\",\"text\":\"hi\",\"attachments\":-1}")).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void aNegativeSeatCountIsRefusedAndTheEventCanStillBeOpened() {
        for (var path : new String[] {"/ticket-events/{e}", "/booking-events/{e}"}) {
            var event = fresh("event");
            assertThat(mvc.put().uri(path + "?seats=-1", event)).hasStatus(HttpStatus.BAD_REQUEST);
            assertThat(mvc.put().uri(path + "?seats=5", event)).hasStatusOk();
        }
    }

    @Test
    void openingAnOpenEventIsAConflictAndKeepsItsSeats() {
        for (var path : new String[] {"/ticket-events/{e}", "/booking-events/{e}"}) {
            var event = fresh("event");
            assertThat(mvc.put().uri(path + "?seats=1", event)).hasStatusOk();
            assertThat(mvc.put().uri(path + "?seats=1", event)).hasStatus(HttpStatus.CONFLICT);
        }
        var booked = fresh("event");
        assertThat(mvc.put().uri("/booking-events/{e}?seats=1", booked)).hasStatusOk();
        assertThat(mvc.post().uri("/booking-events/{e}/bookings?strategy=transact&buyer=ana", booked)).hasStatusOk()
                .bodyJson().extractingPath("$.outcome").isEqualTo("booked");
        assertThat(mvc.put().uri("/booking-events/{e}?seats=1", booked)).hasStatus(HttpStatus.CONFLICT);
        assertThat(mvc.post().uri("/booking-events/{e}/bookings?strategy=transact&buyer=ben", booked)).hasStatusOk()
                .bodyJson().extractingPath("$.outcome").isEqualTo("sold-out");
    }

    @Test
    void anEventThatWasNeverOpenedIsNotFound() {
        var event = fresh("event");
        assertThat(mvc.get().uri("/ticket-events/{e}", event)).hasStatus(HttpStatus.NOT_FOUND);
        for (var strategy : new String[] {"read-then-put", "conditional"}) {
            assertThat(mvc.post().uri("/ticket-events/{e}/tickets?strategy={s}&buyer=ana", event, strategy)).hasStatus(HttpStatus.NOT_FOUND);
        }
        for (var strategy : new String[] {"two-writes", "transact"}) {
            assertThat(mvc.post().uri("/booking-events/{e}/bookings?strategy={s}&buyer=ana", event, strategy)).hasStatus(HttpStatus.NOT_FOUND);
        }
    }

    @Test
    void aReviewForABusinessThatDoesNotExistIsNotFoundAndCreatesNothing() {
        var business = fresh("biz");
        assertThat(mvc.post().uri("/businesses/{b}/reviews?strategy=embedded-reviews", business).contentType(MediaType.APPLICATION_JSON)
                .content("{\"author\":\"ana\",\"stars\":5,\"text\":\"great\"}")).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(mvc.get().uri("/businesses/{b}?strategy=embedded-reviews", business)).hasStatus(HttpStatus.NOT_FOUND);
    }
}
