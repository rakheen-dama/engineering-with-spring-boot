package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import com.engineeringwithspringboot.ml.harmfulcontent.store.OnlineStore.Activity;
import org.springframework.stereotype.Component;

/** Score at upload, and again whenever behaviour crosses a milestone (features.yaml's triggers). */
@Component("retrigger")
class Retrigger implements TriggerPolicy {

    private final Milestones milestones;

    Retrigger(Milestones milestones) {
        this.milestones = milestones;
    }

    @Override
    public boolean onUpload() {
        return milestones.onCreate();
    }

    @Override
    public boolean onActivity(Activity activity) {
        return milestones.crossed(activity);
    }
}
