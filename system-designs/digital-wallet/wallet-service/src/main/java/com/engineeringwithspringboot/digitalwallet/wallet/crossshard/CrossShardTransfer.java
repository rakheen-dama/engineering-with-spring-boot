package com.engineeringwithspringboot.digitalwallet.wallet.crossshard;

import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shard;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.TransferRequest;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.TransferResult;

/**
 * Episode 12: a transfer between two users whose accounts live on different shards, so no one local transaction can
 * hold both sides. Each shard's own books still balance: the payer's shard moves the money into what it owes the
 * payee's shard ({@code sys:due-to:<payee shard>}), and the payee's shard takes it out of what the payer's shard sent
 * it ({@code sys:due-from:<payer shard>}). Once both sides are done, the two system accounts cancel out.
 */
public interface CrossShardTransfer {

    TransferResult transfer(Shard from, Shard to, TransferRequest request);
}
