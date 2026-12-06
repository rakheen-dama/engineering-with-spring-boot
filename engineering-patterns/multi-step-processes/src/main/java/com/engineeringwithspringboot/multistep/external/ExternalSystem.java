package com.engineeringwithspringboot.multistep.external;

import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The fake services keep their data in our Postgres so tests can inspect it, but
 * they are other companies' systems. Each call commits in its own transaction, so
 * nothing in our code (a rollback, a crash) can undo what they did.
 */
@Component
public class ExternalSystem {

    private final TransactionTemplate ownTransaction;

    public ExternalSystem(PlatformTransactionManager transactionManager) {
        this.ownTransaction = new TransactionTemplate(transactionManager);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public <T> T call(Supplier<T> work) {
        return ownTransaction.execute(status -> work.get());
    }

    public void run(Runnable work) {
        ownTransaction.executeWithoutResult(status -> work.run());
    }
}
