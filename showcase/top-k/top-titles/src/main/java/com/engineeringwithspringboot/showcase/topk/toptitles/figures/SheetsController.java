package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Kind;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Refused;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Refused.Code;
import com.engineeringwithspringboot.showcase.topk.toptitles.web.MayAnswer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.nio.charset.StandardCharsets;
import java.util.stream.Stream;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Hours, days and months that are over. */
@RestController
class SheetsController {

    private static final MediaType CSV = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final Figures figures;

    SheetsController(Figures figures) {
        this.figures = figures;
    }

    @GetMapping("/v1/sheets")
    @Operation(operationId = "sheets", summary = "Every closed hour, day and month there is a sheet of")
    @MayAnswer({Code.FIGURES_UNAVAILABLE, Code.BUSY})
    SheetsAnswer sheets() {
        return figures.sheets();
    }

    @GetMapping("/v1/sheets/{kind}/{id}")
    @Operation(operationId = "sheet", summary = "One sheet")
    @MayAnswer({Code.INVALID_REQUEST, Code.NOT_FOUND, Code.FIGURES_UNAVAILABLE, Code.BUSY})
    SheetAnswer sheet(@Parameter(schema = @Schema(implementation = Kind.class)) @PathVariable String kind, @PathVariable String id,
                      @RequestParam(defaultValue = Limit.USUAL) @Limit int limit) {
        return figures.sheet(known(kind), id, limit);
    }

    @GetMapping("/v1/sheets/{kind}/{id}/csv")
    @Operation(operationId = "sheetCsv", summary = "One sheet as a file", responses = @ApiResponse(responseCode = "200",
            content = @Content(mediaType = "text/csv", schema = @Schema(type = "string"))))
    @MayAnswer({Code.NOT_FOUND, Code.FIGURES_UNAVAILABLE, Code.BUSY})
    ResponseEntity<byte[]> csv(@Parameter(schema = @Schema(implementation = Kind.class)) @PathVariable String kind, @PathVariable String id) {
        var sheet = figures.sheet(known(kind), id, Limit.ALL);
        return ResponseEntity.ok().contentType(CSV).header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"dueslip-%s-%s-%s.csv\""
                .formatted(sheet.kind().key(), sheet.id(), sheet.status().key())).body(SheetCsv.of(sheet));
    }

    private static Kind known(String kind) {
        return Stream.of(Kind.values()).filter(k -> k.key().equals(kind)).findFirst().orElseThrow(() -> new Refused(Code.NOT_FOUND));
    }
}
