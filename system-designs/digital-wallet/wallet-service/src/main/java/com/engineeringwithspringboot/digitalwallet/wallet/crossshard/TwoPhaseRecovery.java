package com.engineeringwithspringboot.digitalwallet.wallet.crossshard;

import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shards;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * The coordinator coming back (episode 12's two-phase option): at startup, every transaction this service left
 * prepared is finished. Committed if the decision was logged (every shard had prepared), rolled back otherwise. Until
 * this runs, a prepared transaction holds its locks: that wait is the cost two-phase commit pays for atomicity.
 */
@Component
class TwoPhaseRecovery implements SmartInitializingSingleton {

    private final Shards shards;

    TwoPhaseRecovery(Shards shards) {
        this.shards = shards;
    }

    @Override
    public void afterSingletonsInstantiated() {
        var log = shards.get(0).db();
        for (var shard : shards.all()) {
            var prepared = shard.db().sql("""
                    SELECT gid FROM pg_prepared_xacts WHERE database = current_database() AND gid LIKE 'wallet:%'""")
                    .query(String.class).list();
            for (var gid : prepared) {
                var id = gid.split(":")[1];
                var commit = log.sql("SELECT count(*) FROM two_phase_log WHERE gid = :id AND decision = 'COMMIT'")
                        .param("id", id).query(Long.class).single() > 0;
                shard.db().sql((commit ? "COMMIT PREPARED '" : "ROLLBACK PREPARED '") + gid + "'").update();
            }
        }
        log.sql("DELETE FROM two_phase_log").update();
    }
}
