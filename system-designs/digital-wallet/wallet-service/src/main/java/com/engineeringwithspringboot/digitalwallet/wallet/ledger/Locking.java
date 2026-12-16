package com.engineeringwithspringboot.digitalwallet.wallet.ledger;

import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/** How a posting reads the balances it is about to change, and how it writes them back (episodes 3 and 4). */
public interface Locking {

    /** Reads each row's cached balance; calls {@code afterFirst} once the first row is read. */
    Map<String, Long> read(JdbcClient db, List<String> rows, Runnable afterFirst);

    /** Adds {@code delta} to a row whose balance was {@code read}. */
    void add(JdbcClient db, String row, long read, long delta);
}
