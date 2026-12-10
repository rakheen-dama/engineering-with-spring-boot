package com.engineeringwithspringboot.datamodeling.keys;

import static org.assertj.core.api.Assertions.assertThat;

import com.engineeringwithspringboot.datamodeling.DataModelingTest;
import com.engineeringwithspringboot.datamodeling.db.Cost;
import com.engineeringwithspringboot.datamodeling.keys.UserKeys.Activity;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Episode 1: a user can change their email address. The change writes <b>one row</b>, however much the user has
 * done, and everything they did (300 listings, 200 reviews) still belongs to them afterwards.
 */
@DataModelingTest
public abstract class KeyContractTest {

    @Autowired Map<String, UserKeys> options;
    @Autowired Cost cost;

    protected abstract String strategy();

    @Test
    void changingAnEmailWritesOneRowAndKeepsEverythingLinked() {
        var keys = options.get(strategy());
        String from = "grace-" + UUID.randomUUID() + "@example.com";
        String to = "grace-" + UUID.randomUUID() + "@example.org";
        keys.createUser(from, "Grace", 300, 200);

        var change = cost.of(keys.schema(), () -> keys.changeEmail(from, to));

        assertThat(keys.activity(to)).as("listings and reviews under the new address").isEqualTo(new Activity(300, 200));
        assertThat(keys.activity(from)).as("left under the old address").isEqualTo(new Activity(0, 0));
        assertThat(change.rowsWritten()).as("rows written to change one email address (%d bytes of WAL)",
                change.walBytes()).isLessThanOrEqualTo(1);
    }
}
