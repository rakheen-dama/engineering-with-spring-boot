package com.engineeringwithspringboot.showcase.instagram.feed.neighbours;

import com.engineeringwithspringboot.showcase.instagram.feed.FeedProperties;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Away;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Bounded;
import com.engineeringwithspringboot.showcase.instagram.feed.support.Bounded.TooLong;
import com.engineeringwithspringboot.showcase.instagram.feed.support.OutageLog;
import java.time.Duration;
import java.util.function.Function;
import java.util.function.Supplier;
import org.apache.hc.client5.http.impl.classic.HttpClientBuilder;
import org.apache.hc.core5.util.TimeValue;
import org.apache.hc.core5.util.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Another service, asked with this one's token. Every call may be repeated, and none is repeated here. Whatever isn't an answer is
 * {@link Away}: no connection, too slow, 5xx, and also 401 and 403 (the tokens don't match yet, or any more). An answer that the contract
 * doesn't have is too, with an ERROR line: it is a mistake on one of the two sides, and the next version may not make it.
 */
final class Peer {

    private static final Logger log = LoggerFactory.getLogger(Peer.class);
    private static final int CONNECTIONS = 500;

    private final String name;
    private final FeedProperties.Peer settings;
    private final RestClient.Builder http;
    private final OutageLog outages;

    Peer(String name, FeedProperties.Peer settings, RestClient.Builder http) {
        this.name = name;
        this.settings = settings;
        this.http = http;
        this.outages = new OutageLog(log, name);
    }

    /** One kind of question to it, with its own time limits. */
    final class Line {

        private final RestClient client;

        private Line(RestClient client) {
            this.client = client;
        }

        <T> T ask(Function<RestClient, T> question) {
            try {
                var answer = question.apply(client);
                if (answer == null) {
                    throw new RestClientException("an empty answer");
                }
                outages.answered();
                return answer;
            } catch (HttpStatusCodeException e) {
                if (e.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)) {
                    outages.answered();
                    throw e;                                       // the caller's to read
                }
                if (e.getStatusCode().is5xxServerError() || e.getStatusCode().isSameCodeAs(HttpStatus.UNAUTHORIZED)
                        || e.getStatusCode().isSameCodeAs(HttpStatus.FORBIDDEN)) {
                    outages.failed(e);
                } else {
                    log.error("{} answered {}, which nobody here expected", name, e.getStatusCode());
                }
            } catch (ResourceAccessException e) {
                outages.failed(e);
            } catch (RestClientException e) {
                log.error("{} gave an answer that can't be read ({})", name, e.getClass().getSimpleName());
            }
            throw new Away(name);
        }
    }

    /** A connection is looked at before it is used again, so that a restart over there doesn't fail the next calls. */
    Line line(Duration connect, Duration answer) {
        return new Line(http.clone().baseUrl(settings.url().toString()).defaultHeader("X-Caller-Token", settings.token())
                .requestFactory(ClientHttpRequestFactoryBuilder.httpComponents()
                        .withHttpClientCustomizer(HttpClientBuilder::disableAutomaticRetries)
                        .withConnectionManagerCustomizer(pool -> pool.setMaxConnPerRoute(CONNECTIONS).setMaxConnTotal(CONNECTIONS))
                        .withConnectionConfigCustomizer(connection -> connection.setValidateAfterInactivity(TimeValue.ZERO_MILLISECONDS))
                        .withDefaultRequestConfigCustomizer(request -> request.setConnectionRequestTimeout(Timeout.of(connect)))
                        .build(HttpClientSettings.defaults().withTimeouts(connect, answer)))
                .build());
    }

    /** One question or several, all of them within this time. */
    <T> T within(Duration limit, Supplier<T> questions) {
        try {
            return Bounded.within(limit, questions);
        } catch (TooLong e) {
            throw new Away(name);
        }
    }
}
