package com.engineeringwithspringboot.showcase.uber.city.push;

import com.engineeringwithspringboot.showcase.uber.city.support.Refused.Code;
import com.engineeringwithspringboot.showcase.uber.city.web.Caller;
import com.engineeringwithspringboot.showcase.uber.city.web.MayAnswer;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/** A phone's connection to the push provider. */
@RestController
@ConditionalOnProperty("city.demo")
class PushStreamController {

    private final PushStreams streams;

    PushStreamController(PushStreams streams) {
        this.streams = streams;
    }

    @Operation(operationId = "push", summary = "The driver's push messages, as a stream")
    @MayAnswer(Code.BUSY)
    @GetMapping(path = "/api/driver/push", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    ResponseEntity<StreamingResponseBody> listen(@Caller String driverId, HttpServletRequest request, HttpServletResponse response)
            throws HttpRequestMethodNotSupportedException {
        if (request.getMethod().equals("HEAD")) {                   // Spring brings it here too: a stream whose reader nobody misses
            throw new HttpRequestMethodNotSupportedException("HEAD", List.of("GET"));
        }
        var stream = streams.open(driverId);
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM).body(spring -> {
            try {
                stream.writeTo(response.getOutputStream());         // Spring 7.1.0's own ignores flush(): each event would wait
            } catch (IOException e) {
                // the phone has gone
            }
        });
    }
}
