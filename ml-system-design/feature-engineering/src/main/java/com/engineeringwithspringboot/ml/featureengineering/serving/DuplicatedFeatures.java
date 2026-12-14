package com.engineeringwithspringboot.ml.featureengineering.serving;

import io.lettuce.core.Range;
import io.lettuce.core.api.sync.RedisCommands;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Episode 6, the ❌: the serving team re-implemented the features from the training notebook. It reads the same
 * store and looks right line by line; each difference is small and plausible:
 * <ul>
 *   <li>"the last hour" is the current clock hour (from :00), not the 3,600 seconds before T;</li>
 *   <li>the means and standard deviations were copied from an earlier training run;</li>
 *   <li>the report rate's prior and pseudo-count are the notebook's first guesses (0.01 and 20);</li>
 *   <li>the decayed counter's half-life is read as 5 minutes (the notebook's comment said "~5-10 min");</li>
 *   <li>the creator's removal rate is a plain ratio, not smoothed;</li>
 *   <li>a creator with no decided posts gets a removal rate of 0 ("a clean record"), and no missing flag.</li>
 * </ul>
 * The upload-hour buckets are right: not every line is wrong.
 */
@Component("duplicated")
public class DuplicatedFeatures implements OnlineFeatures {

    private final RedisCommands<String, String> redis;

    public DuplicatedFeatures(RedisCommands<String, String> redis) {
        this.redis = redis;
    }

    @Override
    public float[] columns(String post, long at) {
        Map<String, String> p = redis.hgetall("fe:post:" + post);
        Map<String, String> c = redis.hgetall("fe:creator:" + p.get("creator"));
        long hourStart = at - Math.floorMod(at, 3600);
        long views = redis.zcount("fe:post:" + post + ":view", Range.create(hourStart, at));
        long reports = redis.zcount("fe:post:" + post + ":report", Range.create(hourStart, at));
        Map<String, String> decay = redis.hgetall("fe:post:" + post + ":report:decay:600");
        double decayed = decay.isEmpty() ? 0
                : Double.parseDouble(decay.get("value")) * Math.pow(2, -(at - Long.parseLong(decay.get("at"))) / 300.0);
        long decided = Long.parseLong(c.getOrDefault("decided", "0"));
        long removed = Long.parseLong(c.getOrDefault("removed", "0"));
        int hour = Math.floorMod(Math.floorDiv(Long.parseLong(p.get("uploaded_at")), 3600), 24);
        double ageDays = (at - Long.parseLong(c.get("created_at"))) / 86_400.0;

        var out = new float[16];
        out[0] = (float) ((Math.log1p(Double.parseDouble(c.get("followers"))) - 4.8) / 2.0);
        out[1] = (float) ((Math.log1p(ageDays) - 5.4) / 1.3);
        out[2 + hour / 4] = 1f;
        out[8] = (float) ((Double.parseDouble(p.get("content_score")) - 0.35) / 0.24);
        out[9] = 0f;
        out[10] = (float) ((Math.log1p(views) - 2.2) / 0.83);
        out[11] = (float) ((Math.log((reports + 0.01 * 20) / (views + 20.0)) + 4.6) / 0.4);
        out[12] = (float) ((Math.log1p(decayed) - 0.015) / 0.076);
        double removalRate = decided == 0 ? 0 : (double) removed / decided;
        out[13] = (float) ((removalRate - 0.18) / 0.10);
        out[14] = 0f;
        out[15] = (float) ((Math.log1p(redis.zcard("fe:device:" + c.get("device") + ":creators")) - 0.1) / 0.4);
        return out;
    }
}
