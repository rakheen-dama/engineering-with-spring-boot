package com.engineeringwithspringboot.digitalwallet.wallet.transfer;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Episode 5: how a retried transfer is told from a new one. Both calls run inside the transfer's database transaction:
 * {@link #before} first (an earlier result means "answer with it, do nothing"), {@link #record} once the transfer
 * goes ahead, to write its {@code transactions} row if {@code before} hasn't.
 */
public interface Idempotency {

    Optional<TransferResult> before(JdbcClient db, TransferRequest request, UUID id, String status);

    void record(JdbcClient db, TransferRequest request, UUID id, String status);
}
