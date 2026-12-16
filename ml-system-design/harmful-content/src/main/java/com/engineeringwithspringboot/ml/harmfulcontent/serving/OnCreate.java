package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import com.engineeringwithspringboot.ml.harmfulcontent.store.OnlineStore.Activity;
import org.springframework.stereotype.Component;

/** ❌ Score once, at upload. Whatever views, reports and hides arrive later, nobody asks again. */
@Component("on-create")
class OnCreate implements TriggerPolicy {

    @Override
    public boolean onUpload() {
        return true;
    }

    @Override
    public boolean onActivity(Activity activity) {
        return false;
    }
}
