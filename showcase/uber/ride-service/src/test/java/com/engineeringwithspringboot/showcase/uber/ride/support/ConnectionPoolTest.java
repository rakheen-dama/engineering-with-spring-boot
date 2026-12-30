package com.engineeringwithspringboot.showcase.uber.ride.support;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

class ConnectionPoolTest {

    /** Ten of these, and the service has none left. */
    @Test
    void aConnectionThatCannotBeUsedGoesBack() throws SQLException {
        var hikari = mock(HikariDataSource.class);
        var connection = mock(Connection.class);
        when(hikari.getConnection()).thenReturn(connection);
        doThrow(new SQLException("broken")).when(connection).setNetworkTimeout(any(), anyInt());
        assertThatThrownBy(() -> new ConnectionPool(hikari).getConnection()).hasMessage("broken");
        verify(connection).close();
    }
}
