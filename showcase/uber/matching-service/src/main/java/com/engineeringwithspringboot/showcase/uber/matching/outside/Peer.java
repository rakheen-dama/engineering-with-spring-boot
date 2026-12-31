package com.engineeringwithspringboot.showcase.uber.matching.outside;

import com.engineeringwithspringboot.showcase.uber.matching.MatchingProperties;
import com.engineeringwithspringboot.showcase.uber.matching.search.OurMistake;
import com.engineeringwithspringboot.showcase.uber.matching.support.OutageLog;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Another service, called with this one's token there. Time limits are in the config ({@code spring.http.clients}). What fails is
 * either worth asking again ({@link NoAnswer}: no answer, 5xx, 408) or a mistake of ours ({@link OurMistake}), which is logged; a
 * 4xx that means something is the caller's to read first.
 */
final class Peer {

    private static final Logger log = LoggerFactory.getLogger(Peer.class);

    private final String name;
    private final RestClient http;
    private final boolean ours;
    private final OutageLog outages;

    /** @param ours whether it is a service of Kerbline, with a log of its own */
    Peer(String name, boolean ours, MatchingProperties.Peer settings, RestClient.Builder http) {
        this.name = name;
        this.ours = ours;
        this.http = http.baseUrl(settings.url()).defaultHeader("X-Caller-Token", settings.token()).build();
        this.outages = new OutageLog(log, name);
    }

    <T> T ask(Function<RestClient, T> question) {
        return ask(question, refusal -> null);
    }

    /** @param refused what a 4xx means, or null if it isn't one that the contract gives a meaning here */
    <T> T ask(Function<RestClient, T> question, Function<HttpClientErrorException, T> refused) {
        try {
            var answer = question.apply(http);
            outages.answered();
            return answer;
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode().isSameCodeAs(HttpStatus.REQUEST_TIMEOUT)) {
                throw new NoAnswer(name, e);
            }
            outages.answered();
            var meaning = refused.apply(e);
            if (meaning != null) {
                return meaning;
            }
            throw mistake(e.getStatusCode().toString());
        } catch (HttpServerErrorException | ResourceAccessException e) {
            if (!ours || !OutageLog.saidSo(e)) {
                outages.failed(e);
            }
            throw new NoAnswer(name, e);
        } catch (RestClientException e) {
            throw mistake("an answer that can't be read");
        }
    }

    private OurMistake mistake(String why) {
        var mistake = new OurMistake(name, why);
        log.error("{}", mistake.getMessage());
        return mistake;
    }
}
