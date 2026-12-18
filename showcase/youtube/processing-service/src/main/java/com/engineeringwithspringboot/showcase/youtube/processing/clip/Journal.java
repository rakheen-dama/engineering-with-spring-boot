package com.engineeringwithspringboot.showcase.youtube.processing.clip;

import com.engineeringwithspringboot.showcase.youtube.processing.clip.MediaTasks.PieceDone;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.Piece;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.PieceState;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.QualityPieces;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.State;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.Step;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.StepName;
import com.engineeringwithspringboot.showcase.youtube.processing.clip.Processing.StepState;
import io.temporal.workflow.Workflow;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** What a run remembers about itself. Part of the workflow, so it is the same again after a worker died. */
final class Journal {

    private final Map<StepName, Step> steps = new EnumMap<>(StepName.class);
    private final List<String> qualities = new ArrayList<>();
    private final List<PieceDone[]> pieces = new ArrayList<>();      // by quality, then by piece; null: not done
    private StepName current;

    Journal() {
        for (var step : StepName.values()) {
            steps.put(step, new Step(step, StepState.WAITING, null, null));
        }
    }

    void uploaded(Instant at) {
        steps.put(StepName.UPLOADED, new Step(StepName.UPLOADED, StepState.DONE, null, at));
    }

    void begin(StepName step) {
        current = step;
        steps.put(step, new Step(step, StepState.RUNNING, now(), null));
    }

    void done() {
        end(StepState.DONE);
    }

    void failed() {
        end(StepState.FAILED);
    }

    private void end(StepState state) {
        steps.put(current, new Step(current, state, steps.get(current).startedAt(), now()));
    }

    void planned(List<String> qualityNames, int pieceCount) {
        for (var name : qualityNames) {
            qualities.add(name);
            pieces.add(new PieceDone[pieceCount]);
        }
    }

    void piece(int quality, int piece, PieceDone done) {
        pieces.get(quality)[piece] = done;
    }

    PieceDone piece(int quality, int piece) {
        return pieces.get(quality)[piece];
    }

    int lost() {
        return pieces.stream().flatMap(Arrays::stream).mapToInt(p -> p == null ? 0 : p.lost()).sum();
    }

    Processing processing(String workflowId, State state) {
        var map = new ArrayList<QualityPieces>();
        for (int q = 0; q < qualities.size(); q++) {
            map.add(new QualityPieces(qualities.get(q), Arrays.stream(pieces.get(q)).map(p -> p == null
                    ? new Piece(PieceState.WAITING, 0)
                    : new Piece(p.done() ? PieceState.DONE : PieceState.WAITING, p.tries())).toList()));
        }
        return new Processing(workflowId, state, List.copyOf(steps.values()), Processing.sum(map), map);
    }

    private static Instant now() {
        return Instant.ofEpochMilli(Workflow.currentTimeMillis());
    }
}
