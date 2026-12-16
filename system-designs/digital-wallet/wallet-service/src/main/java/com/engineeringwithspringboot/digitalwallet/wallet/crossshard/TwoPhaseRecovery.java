package com.engineeringwithspringboot.digitalwallet.wallet.crossshard;

import com.engineeringwithspringboot.digitalwallet.wallet.WalletProperties;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shards;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * The coordinator coming back (episode 12's two-phase option): at startup, every transaction this instance left
 * prepared is finished. Committed if the decision was logged (every shard had prepared), rolled back otherwise. Until
 * this runs, a prepared transaction holds its locks: that wait is the cost two-phase commit pays for atomicity.
 * Only this instance's own transactions ({@code wallet:<instance-id>:...}): another instance's may still be between
 * its prepares and its decision, and rolling those back would leave one side committed.
 */
@Component
class TwoPhaseRecovery implements SmartInitializingSingleton {

    private final Shards shards;
    private final String instance;

    TwoPhaseRecovery(Shards shards, WalletProperties properties) {
        this.shards = shards;
        this.instance = properties.instanceId();
    }

    @Override
    public void afterSingletonsInstantiated() {
        var log = shards.get(0).db();
        for (var shard : shards.all()) {
            var prepared = shard.db().sql("""
                    SELECT gid FROM pg_prepared_xacts WHERE database = current_database() AND gid LIKE :mine""")
                    .param("mine", "wallet:" + instance + ":%").query(String.class).list();
            for (var gid : prepared) {
                var id = gid.split(":")[2];
                var commit = log.sql("SELECT count(*) FROM two_phase_log WHERE gid = :gid AND decision = 'COMMIT'")
                        .param("gid", instance + ":" + id).query(Long.class).single() > 0;
                shard.db().sql((commit ? "COMMIT PREPARED '" : "ROLLBACK PREPARED '") + gid + "'").update();
            }
        }
        log.sql("DELETE FROM two_phase_log WHERE gid LIKE :mine").param("mine", instance + ":%").update();
    }
}
