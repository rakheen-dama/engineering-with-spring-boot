package com.engineeringwithspringboot.showcase.topk.gateway;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.io.UncheckedIOException;
import java.util.Set;
import org.springframework.cloud.gateway.server.mvc.common.MvcUtils;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * A 401 or 403 goes on to the client only if it is about the client: what loan-ingest says of a desk's pass. Any other is about
 * the gateway, whose caller token wasn't taken. A desk that read it would give its loans up for good, so it is the service's
 * failure ({@code UpstreamErrors}): a 502, and a line in the log.
 */
final class OurToken {

    private static final Set<String> ABOUT_THE_CLIENT = Set.of("pass-invalid", "desk-blocked");
    /** No problem of ours is longer; the rest of a longer one is passed on unread. */
    private static final int ENOUGH = 64 * 1024;

    private OurToken() {
    }

    static void check(ServerRequest request, ServerResponse response) {
        var status = response.statusCode();
        if (!status.isSameCodeAs(HttpStatus.UNAUTHORIZED) && !status.isSameCodeAs(HttpStatus.FORBIDDEN)) {
            return;
        }
        if (!(request.attributes().get(MvcUtils.CLIENT_RESPONSE_INPUT_STREAM_ATTR) instanceof InputStream body)) {
            throw new NotTaken(status.value());
        }
        try {
            var start = body.readNBytes(ENOUGH);
            if (!ABOUT_THE_CLIENT.contains(code(start))) {
                throw new NotTaken(status.value());
            }
            request.attributes().put(MvcUtils.CLIENT_RESPONSE_INPUT_STREAM_ATTR, new SequenceInputStream(new ByteArrayInputStream(start), body));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String code(byte[] problem) {
        try {
            return JsonMapper.shared().readTree(problem).path("code").asString("");
        } catch (JacksonException e) {
            return "";
        }
    }

    private static final class NotTaken extends IllegalStateException {
        NotTaken(int status) {
            super("it didn't take our caller token: " + status);
        }
    }
}
