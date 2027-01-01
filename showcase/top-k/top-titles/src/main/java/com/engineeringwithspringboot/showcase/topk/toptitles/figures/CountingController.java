package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.Refused.Code;
import com.engineeringwithspringboot.showcase.topk.toptitles.web.MayAnswer;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** The counting room. The gateway lets nobody through to it where it is switched off. */
@RestController
class CountingController {

    private final Figures figures;

    CountingController(Figures figures) {
        this.figures = figures;
    }

    @GetMapping("/api/counting")
    @Operation(operationId = "counting", summary = "How counting is doing")
    @MayAnswer({Code.NOT_FOUND, Code.FIGURES_UNAVAILABLE, Code.BUSY})
    CountingAnswer counting() {
        return figures.counting();
    }
}
