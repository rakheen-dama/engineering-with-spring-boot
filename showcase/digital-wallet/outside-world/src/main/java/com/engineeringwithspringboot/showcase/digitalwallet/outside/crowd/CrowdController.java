package com.engineeringwithspringboot.showcase.digitalwallet.outside.crowd;

import com.engineeringwithspringboot.showcase.digitalwallet.outside.support.InvalidInput;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The simulated crowd (contracts/openapi/demo-api.yaml). */
@RestController
@RequestMapping("/api/demo/crowd/runs")
class CrowdController {

    private static final String HANDLE = "[a-z0-9-]{3,30}";
    private static final String IS_A_HANDLE = "must be 3 to 30 of a-z, 0-9 and -";

    record NewRun(@NotNull @Pattern(regexp = "lunch_rush|back_and_forth", message = "must be lunch_rush or back_and_forth")
                  String kind,
                  @Pattern(regexp = HANDLE, message = IS_A_HANDLE) String shop,
                  @Size(min = 2, max = 2, message = "must be two people")
                  List<@NotNull @Pattern(regexp = HANDLE, message = IS_A_HANDLE) String> people) {
    }

    record RunList(List<CrowdRun> items) {
    }

    private final Crowd crowd;

    CrowdController(Crowd crowd) {
        this.crowd = crowd;
    }

    @Operation(summary = "The crowd's runs, newest first, at most 10")
    @GetMapping
    RunList runs() {
        return new RunList(crowd.latest());
    }

    @Operation(summary = "Start the lunch rush, or back and forth")
    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    CrowdRun start(@Valid @RequestBody NewRun run) {
        if (run.kind().equals("lunch_rush")) {
            only("shop", run.shop(), "people", run.people());
            return crowd.lunchRush(run.shop());
        }
        only("people", run.people(), "shop", run.shop());
        if (run.people().getFirst().equals(run.people().getLast())) {
            throw new InvalidInput("people", "must be two different people");
        }
        return crowd.backAndForth(run.people());
    }

    @Operation(summary = "One run and its tally so far")
    @GetMapping("/{id}")
    CrowdRun run(@PathVariable String id) {
        return crowd.find(id);
    }

    private static void only(String field, Object value, String other, Object otherValue) {
        if (value == null) {
            throw new InvalidInput(field, "is needed for this kind of run");
        }
        if (otherValue != null) {
            throw new InvalidInput(other, "is not a field of this kind of run");
        }
    }
}
