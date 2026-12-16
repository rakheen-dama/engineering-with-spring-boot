package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import com.engineeringwithspringboot.ml.harmfulcontent.model.FeatureSpec;
import com.engineeringwithspringboot.ml.harmfulcontent.store.OnlineStore.Activity;
import java.util.Arrays;
import org.springframework.stereotype.Component;

/**
 * features.yaml's trigger rule: an update is worth a new score when, since the counters last moved, the report count
 * reached a power of two (1, 2, 4, ...) or the views reached a milestone. Several milestones in one update are one
 * score.
 */
@Component
public class Milestones {

    private final FeatureSpec.Triggers triggers;

    public Milestones(FeatureSpec spec) {
        this.triggers = spec.triggers();
    }

    public boolean onCreate() {
        return triggers.onCreate();
    }

    public boolean crossed(Activity a) {
        return reportsReached(a.reports()) > reportsReached(a.reportsBefore())
                || viewsReached(a.views()) > viewsReached(a.viewsBefore());
    }

    private static long reportsReached(long reports) {
        return reports < 1 ? 0 : 64 - Long.numberOfLeadingZeros(reports);   // milestones 1, 2, 4, ... <= reports
    }

    private int viewsReached(long views) {
        int i = Arrays.binarySearch(triggers.viewCounts(), views);
        return i >= 0 ? i + 1 : -i - 1;                                     // milestones <= views
    }
}
