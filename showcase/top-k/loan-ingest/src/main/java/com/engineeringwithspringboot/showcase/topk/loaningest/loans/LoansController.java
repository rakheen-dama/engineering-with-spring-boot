package com.engineeringwithspringboot.showcase.topk.loaningest.loans;

import com.engineeringwithspringboot.showcase.topk.loaningest.kafka.Recorder;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused.Code;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Times;
import com.engineeringwithspringboot.showcase.topk.loaningest.web.MayAnswer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.time.InstantSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The one call that desks need (contracts/openapi/handing-in.yaml). */
@RestController
public class LoansController {

    public static final String PATH = "/v1/loans";
    /** The request's attribute that says which desk's pass it had. */
    public static final String DESK = "desk-id";

    /** @param acceptedAt after the commit: once a board says a later countedUpTo, these loans are in it */
    record Accepted(@Schema(requiredMode = Schema.RequiredMode.REQUIRED) int accepted,
                    @Schema(requiredMode = Schema.RequiredMode.REQUIRED, format = "date-time") String acceptedAt) {
    }

    private final Checks checks;
    private final Recorder recorder;
    private final InstantSource clock;

    LoansController(Checks checks, Recorder recorder, InstantSource clock) {
        this.checks = checks;
        this.recorder = recorder;
        this.clock = clock;
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(operationId = "handIn", summary = "Hand in up to 500 loans, all or none")
    @ApiResponse(responseCode = "202", description = "Every loan of the request is recorded and will be counted once")
    @MayAnswer({Code.INVALID_REQUEST, Code.PASS_INVALID, Code.DESK_BLOCKED, Code.BODY_TOO_LARGE, Code.UNSUPPORTED_MEDIA_TYPE,
            Code.TOO_OLD, Code.CLOCK_AHEAD, Code.BUSY, Code.NOT_RECORDED})
    Accepted handIn(@Parameter(hidden = true) @RequestAttribute(DESK) String deskId,
                    @Parameter(required = true, schema = @Schema(pattern = "^" + Checks.IDEMPOTENCY_KEY + "$"),
                            description = "One per request, sent again with every repeat")
                    @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
                    @RequestBody Loans body) {
        var events = checks.check(idempotencyKey, body.loans(), clock.instant());
        recorder.record(RequestKey.of(deskId, idempotencyKey, body.loans()), events);
        return new Accepted(events.size(), Times.text(clock.instant()));
    }
}
