package com.engineeringwithspringboot.ml.harmfulcontent.serving;

import com.engineeringwithspringboot.ml.harmfulcontent.store.OnlineStore.Activity;

/** Episode 9: when the system asks the model about a post. Beans named by their key (?trigger=). */
public interface TriggerPolicy {

    boolean onUpload();

    boolean onActivity(Activity activity);
}
