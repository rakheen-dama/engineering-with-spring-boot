package com.engineeringwithspringboot.ml.featureengineering.serving;

import com.engineeringwithspringboot.ml.featureengineering.model.FeatureParams;
import com.engineeringwithspringboot.ml.featureengineering.model.FeatureParams.DriftReference;
import com.engineeringwithspringboot.ml.featureengineering.store.RawInputs;
import java.util.ArrayDeque;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Episode 8, the fix: watch the distribution of an input the server receives against training's, and stop using
 * the input when they part.
 *
 * <p>The reference is training's deciles of the input (feature_params.json). Over the last {@code window} values
 * served, the guard computes the population stability index, PSI = sum over bins of (o - e) * ln(o / e), with o the
 * share of recent values in a bin and e training's. Above {@code psi-threshold} it trips and stays tripped until
 * {@link #reset()}: from then on the input is served as absent. The model knows what absent means: training dropped
 * the input at random ({@code train_dropout} in the spec) and gave it a missing indicator.
 */
@Component("guarded")
public class PsiGuard implements DriftGuard {

    private static final double FLOOR = 1e-4;     // an empty bin would make ln(o / e) infinite

    private final DriftReference reference;
    private final int window;
    private final double threshold;
    private final ArrayDeque<Integer> recent = new ArrayDeque<>();
    private final int[] counts;
    private boolean tripped;
    private long seen;
    private long trippedAfter = -1;
    private double lastPsi;

    public PsiGuard(FeatureParams params, @Value("${ewsb.drift.window}") int window,
                    @Value("${ewsb.drift.psi-threshold}") double threshold) {
        this.reference = params.driftReference();
        this.window = window;
        this.threshold = threshold;
        this.counts = new int[reference.edges().length + 1];
    }

    @Override
    public synchronized RawInputs check(RawInputs inputs) {
        Double value = inputs.get(reference.input());
        if (value != null) {
            seen++;
            int bin = bin(value);
            recent.addLast(bin);
            counts[bin]++;
            if (recent.size() > window) counts[recent.removeFirst()]--;
            if (recent.size() == window) {
                lastPsi = psi();
                if (!tripped && lastPsi > threshold) {
                    tripped = true;
                    trippedAfter = seen;
                }
            }
        }
        return tripped ? inputs.with(reference.input(), null) : inputs;
    }

    private int bin(double value) {
        int bin = 0;
        while (bin < reference.edges().length && reference.edges()[bin] <= value) bin++;
        return bin;
    }

    private double psi() {
        double psi = 0;
        for (int i = 0; i < counts.length; i++) {
            double o = Math.max((double) counts[i] / window, FLOOR), e = Math.max(reference.expected()[i], FLOOR);
            psi += (o - e) * Math.log(o / e);
        }
        return psi;
    }

    @Override
    public synchronized void reset() {
        recent.clear();
        java.util.Arrays.fill(counts, 0);
        tripped = false;
        seen = 0;
        trippedAfter = -1;
        lastPsi = 0;
    }

    public synchronized boolean tripped() {
        return tripped;
    }

    /** How many values the guard had seen when it tripped; -1 if it hasn't. */
    public synchronized long trippedAfter() {
        return trippedAfter;
    }

    public synchronized double lastPsi() {
        return lastPsi;
    }
}
