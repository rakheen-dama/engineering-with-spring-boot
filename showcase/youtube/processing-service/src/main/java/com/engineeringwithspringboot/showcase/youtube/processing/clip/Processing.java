package com.engineeringwithspringboot.showcase.youtube.processing.clip;

import com.fasterxml.jackson.annotation.JsonValue;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * One run as the page shows it: {@code Processing} in contracts/openapi/public-api.yaml. The same object answers
 * {@code steps} while the run lasts and is kept with the clip afterwards.
 */
public record Processing(String workflowId, State state, List<Step> steps, Pieces pieces, List<QualityPieces> qualities) {

    public enum State { RUNNING, FINISHED;

        @JsonValue
        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum StepName { UPLOADED, CHECKED, CUT, TRANSCODED, PUBLISHED;

        @JsonValue
        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum StepState { WAITING, RUNNING, DONE, FAILED;

        @JsonValue
        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public enum PieceState { WAITING, RUNNING, DONE;

        @JsonValue
        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    public record Step(StepName step, StepState state, Instant startedAt, Instant endedAt) {
    }

    /** {@code tries}: how often transcoding a piece was started. */
    public record Pieces(int total, int done, int tries) {
    }

    public record QualityPieces(String name, List<Piece> pieces) {
    }

    public record Piece(PieceState state, int tries) {
    }

    /** The sums over {@code qualities}; null until the clip is cut. */
    public static Pieces sum(List<QualityPieces> qualities) {
        if (qualities.isEmpty()) {
            return null;
        }
        var all = qualities.stream().flatMap(q -> q.pieces().stream()).toList();
        return new Pieces(all.size(), (int) all.stream().filter(p -> p.state() == PieceState.DONE).count(),
                all.stream().mapToInt(Piece::tries).sum());
    }
}
