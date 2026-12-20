package com.engineeringwithspringboot.newsfeed.systemtests.ep01;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.engineeringwithspringboot.newsfeed.systemtests.support.Service;
import com.engineeringwithspringboot.newsfeed.systemtests.support.SystemTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ResourceNotFoundException;

/** Every service has its own tables, and can't reach another's: for its access key they don't exist. */
class OwnershipTest extends SystemTest {

    @Test
    void aServiceSeesItsOwnTablesOnly() {
        assertThat(tables(Service.POSTS)).containsExactlyInAnyOrder("posts", "stream-positions");
        assertThat(tables(Service.FOLLOWS)).containsExactlyInAnyOrder("follows", "accounts", "stream-positions");
        assertThat(tables(Service.FEED)).containsExactlyInAnyOrder("feed-entries", "feed-lists", "readers");
        assertThatThrownBy(() -> client(Service.FEED).describeTable(b -> b.tableName("posts")))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    private List<String> tables(Service service) {
        return client(service).listTables().tableNames();
    }

    private DynamoDbClient client(Service service) {
        return system.bean(service, DynamoDbClient.class);
    }
}
