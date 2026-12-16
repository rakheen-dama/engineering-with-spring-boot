package com.engineeringwithspringboot.digitalwallet.wallet.transfer;

import com.engineeringwithspringboot.digitalwallet.wallet.crossshard.CrossShardTransfer;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Transactions;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shards;
import com.engineeringwithspringboot.digitalwallet.wallet.web.ApiException;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** P2P transfers: on one shard, one local transaction (episodes 2-5); across shards, episode 12's option. */
@Component
public class TransferService {

    private final Shards shards;
    private final Posting posting;
    private final CrossShardTransfer crossShard;
    private final Transactions transactions;

    TransferService(Shards shards, Posting posting, CrossShardTransfer crossShard, Transactions transactions) {
        this.shards = shards;
        this.posting = posting;
        this.crossShard = crossShard;
        this.transactions = transactions;
    }

    public TransferResult transfer(TransferRequest request) {
        if (request.amount() <= 0) {
            throw ApiException.badRequest("amount must be a positive number of cents");
        }
        if (request.from() == null || request.to() == null || request.from().equals(request.to())) {
            throw ApiException.badRequest("from and to must be two different accounts");
        }
        var from = shards.ofAccount(request.from());
        var to = shards.ofAccount(request.to());
        return from.index() == to.index()
                ? posting.transfer(from, request)
                : crossShard.transfer(from, to, request);
    }

    /** A transfer as its payer's shard sees it (a cross-shard one: PENDING, COMPLETED or REVERSED). */
    public TransferResult find(UUID id) {
        for (var shard : shards.all()) {
            var row = transactions.byId(shard.db(), id).filter(r -> r.kind().equals("TRANSFER"));
            if (row.isPresent()) {
                return TransferResult.of(row.get(), false);
            }
        }
        throw ApiException.notFound("no transfer " + id);
    }
}
