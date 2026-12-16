package com.engineeringwithspringboot.digitalwallet.wallet;

import com.engineeringwithspringboot.digitalwallet.wallet.account.Accounts;
import com.engineeringwithspringboot.digitalwallet.wallet.crossshard.CrossShardTransfer;
import com.engineeringwithspringboot.digitalwallet.wallet.crossshard.CrossShardTwoCommits;
import com.engineeringwithspringboot.digitalwallet.wallet.crossshard.Saga;
import com.engineeringwithspringboot.digitalwallet.wallet.crossshard.SagaRelay;
import com.engineeringwithspringboot.digitalwallet.wallet.crossshard.TwoPhaseCommit;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.AsyncBalance;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.ForUpdate;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Hooks;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.HotAccountPolicy;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.LockedHotAccount;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Locking;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.NoLock;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Postings;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.SubAccounts;
import com.engineeringwithspringboot.digitalwallet.wallet.ledger.Transactions;
import com.engineeringwithspringboot.digitalwallet.wallet.notify.InlineNotifier;
import com.engineeringwithspringboot.digitalwallet.wallet.notify.Notifier;
import com.engineeringwithspringboot.digitalwallet.wallet.notify.OutboxNotifier;
import com.engineeringwithspringboot.digitalwallet.wallet.shard.Shards;
import com.engineeringwithspringboot.digitalwallet.wallet.trace.TraceContexts;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.CheckFirst;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.Idempotency;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.NoIdempotency;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.OneTransaction;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.Posting;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.TwoCommits;
import com.engineeringwithspringboot.digitalwallet.wallet.transfer.UniqueKey;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** Each episode's option, chosen by a {@code wallet.*} property (WalletProperties). */
@Configuration
class Options {

    @Bean
    Locking locking(WalletProperties p) {
        return switch (p.locking()) {
            case NONE -> new NoLock();
            case FOR_UPDATE -> new ForUpdate(p.lockOrder());
        };
    }

    @Bean
    HotAccountPolicy hotAccounts(WalletProperties p, Accounts accounts) {
        return switch (p.hotAccounts()) {
            case LOCKED -> new LockedHotAccount();
            case SUB_ACCOUNTS -> new SubAccounts(accounts);
            case ASYNC_BALANCE -> new AsyncBalance();
        };
    }

    @Bean
    Idempotency idempotency(WalletProperties p, Transactions transactions) {
        return switch (p.idempotency()) {
            case NONE -> new NoIdempotency(transactions);
            case CHECK_FIRST -> new CheckFirst(transactions);
            case UNIQUE_KEY -> new UniqueKey(transactions);
        };
    }

    @Bean
    Notifier notifier(WalletProperties p, RestClient.Builder http, JsonMapper json, TraceContexts traces) {
        return switch (p.notifications()) {
            case INLINE -> new InlineNotifier(Http.client(http, p.notificationService().url(), p.notificationService().timeout()));
            case OUTBOX -> new OutboxNotifier(p.topic(), json, traces);
        };
    }

    @Bean
    Posting posting(WalletProperties p, Idempotency idempotency, Postings postings, Notifier notifier, Hooks hooks) {
        return switch (p.posting()) {
            case TWO_COMMITS -> new TwoCommits(idempotency, postings, notifier, hooks, p.springIsolation());
            case ONE_TRANSACTION -> new OneTransaction(idempotency, postings, notifier, hooks, p.springIsolation());
        };
    }

    @Bean
    CrossShardTransfer crossShard(WalletProperties p, Shards shards, Idempotency idempotency, Postings postings,
                                  Transactions transactions, Notifier notifier, SagaRelay relay, TraceContexts traces,
                                  Hooks hooks) {
        return switch (p.crossShard()) {
            case TWO_COMMITS -> new CrossShardTwoCommits(idempotency, postings, transactions, notifier, hooks, p.springIsolation());
            case TWO_PHASE -> new TwoPhaseCommit(shards, p.instanceId(), idempotency, postings, transactions, notifier, hooks);
            case SAGA -> new Saga(idempotency, postings, relay, traces, hooks, p.springIsolation());
        };
    }

    /** {@code wallet.transactions}, keyed by transaction id. */
    @Bean
    NewTopic transactionsTopic(WalletProperties p) {
        return TopicBuilder.name(p.topic()).partitions(3).replicas(1).build();
    }
}
