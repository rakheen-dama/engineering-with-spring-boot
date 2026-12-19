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
import java.util.stream.IntStream;

/** What a run remembers about itself. Part of the workflow, so it is the same again after a worker died. */
final class Journal {

    private final Map<StepName, Step> steps = new EnumMap<>(StepName.class);
    private final List<String> qualities = new ArrayList<>();
    private final List<PieceDone[]> pieces = new ArrayList<>();      // by quality, then by piece; null: not done
    private Map<String, Integer> started = Map.of();               // by task, when the clip was refused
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

    void started(Map<String, Integer> triesByTask) {
        started = triesByTask;
    }

    private Piece piece(PieceDone piece, String task) {
        int before = started.getOrDefault(task, 0);
        return piece == null ? new Piece(PieceState.WAITING, before)
                : new Piece(piece.done() ? PieceState.DONE : PieceState.WAITING, Math.max(before, piece.tries()));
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
            var name = qualities.get(q);
            var row = pieces.get(q);
            map.add(new QualityPieces(name, IntStream.range(0, row.length)
                    .mapToObj(p -> piece(row[p], ProcessClipRun.pieceTask(name, p))).toList()));
        }
        return new Processing(workflowId, state, List.copyOf(steps.values()), Processing.sum(map), map);
    }

    private static Instant now() {
        return Instant.ofEpochMilli(Workflow.currentTimeMillis());
    }
}
