package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import com.engineeringwithspringboot.showcase.topk.toptitles.catalogue.Catalogue;
import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Window;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Refused;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Refused.Code;
import com.engineeringwithspringboot.showcase.topk.toptitles.web.MayAnswer;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Pattern;
import java.util.stream.Stream;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** What is going out most, and where one title stands. */
@RestController
class BoardController {

    private final Figures figures;
    private final TitlePages titlePages;

    BoardController(Figures figures, TitlePages titlePages) {
        this.figures = figures;
        this.titlePages = titlePages;
    }

    @GetMapping("/v1/board/{window}")
    @Operation(operationId = "board", summary = "A window's most lent titles")
    @MayAnswer({Code.INVALID_REQUEST, Code.NOT_FOUND, Code.FIGURES_UNAVAILABLE, Code.BUSY})
    BoardAnswer board(@Parameter(schema = @Schema(implementation = Window.class)) @PathVariable String window,
                      @RequestParam(defaultValue = Limit.USUAL) @Limit int limit) {
        return figures.board(Stream.of(Window.values()).filter(known -> known.key().equals(window)).findFirst()
                .orElseThrow(() -> new Refused(Code.NOT_FOUND)), limit);
    }

    @GetMapping("/v1/titles/{titleId}")
    @Operation(operationId = "title", summary = "Where one title stands in the four windows and on the last seven day sheets")
    @MayAnswer({Code.INVALID_REQUEST, Code.FIGURES_UNAVAILABLE, Code.BUSY})
    TitleAnswer title(@PathVariable @Pattern(regexp = Catalogue.TITLE_ID, message = "must be a title's id") String titleId) {
        return titlePages.title(titleId);
    }
}
