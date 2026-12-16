package com.engineeringwithspringboot.digitalwallet.wallet.account;

import com.engineeringwithspringboot.digitalwallet.wallet.shard.AccountIds;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shards;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * The accounts the wallet itself owns, on every shard, made before the service takes requests. They are the other
 * side of every movement of money that comes from or goes to the outside world:
 * <ul>
 *   <li>{@code sys:funding}: debited for every top-up, so its balance is minus what came in (hot);
 *   <li>{@code sys:in-transit}: cash-outs held, waiting for the network to pay or fail them (hot);
 *   <li>{@code sys:paid-out}: what the network has paid out (hot);
 *   <li>{@code sys:due-to:n} / {@code sys:due-from:n}: episode 12, transfers between this shard and shard n.
 * </ul>
 * Every top-up touches {@code sys:funding}: a hot account (episode 10), so the three get sub-accounts.
 */
@Component
class SystemAccounts implements SmartInitializingSingleton {

    private final Shards shards;
    private final Accounts accounts;

    SystemAccounts(Shards shards, Accounts accounts) {
        this.shards = shards;
        this.accounts = accounts;
    }

    @Override
    public void afterSingletonsInstantiated() {
        for (var shard : shards.all()) {
            create(shard.db(), AccountIds.FUNDING, true, true);
            create(shard.db(), AccountIds.IN_TRANSIT, true, false);
            create(shard.db(), AccountIds.PAID_OUT, true, false);
            for (var other : shards.all()) {
                if (other.index() != shard.index()) {
                    create(shard.db(), AccountIds.dueTo(other.index()), false, true);
                    create(shard.db(), AccountIds.dueFrom(other.index()), false, true);
                }
            }
        }
    }

    private void create(org.springframework.jdbc.core.simple.JdbcClient db, String id, boolean hot, boolean allowNegative) {
        db.sql("""
                INSERT INTO accounts (id, kind, hot, allow_negative) VALUES (:id, 'SYSTEM', :hot, :negative)
                ON CONFLICT (id) DO NOTHING""")
                .param("id", id).param("hot", hot).param("negative", allowNegative).update();
        if (hot) {
            accounts.createSubAccounts(db, id, "SYSTEM", allowNegative);
        }
    }
}
