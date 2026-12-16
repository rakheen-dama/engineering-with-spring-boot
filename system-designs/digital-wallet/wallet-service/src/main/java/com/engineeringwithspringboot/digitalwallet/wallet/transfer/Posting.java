package com.engineeringwithspringboot.digitalwallet.wallet.transfer;

import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shard;

/** Episode 2: how a transfer's two sides are grouped into database transactions (both accounts on one shard). */
public interface Posting {

    TransferResult transfer(Shard shard, TransferRequest request);
}
