package com.engineeringwithspringboot.showcase.uber.ride.support;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/** Spring Boot's pool with Spring Boot's settings ({@code spring.datasource.*}), inside {@link ConnectionPool}. */
@Configuration(proxyBeanMethods = false)
class Database {

    @Bean
    ConnectionPool dataSource(DataSourceProperties properties, Environment environment) {
        var pool = properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        Binder.get(environment).bind("spring.datasource.hikari", Bindable.ofInstance(pool));
        return new ConnectionPool(pool);
    }
}
