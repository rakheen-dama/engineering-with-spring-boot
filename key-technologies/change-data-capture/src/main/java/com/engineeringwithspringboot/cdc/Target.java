package com.engineeringwithspringboot.cdc;

import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The second Postgres server: database {@code warehouse} (episode 4) and database {@code shop_v2}, the one we
 * migrate onto (episode 5). Deliberately not DataSource beans: a second DataSource bean would switch off
 * Spring Boot's own, which belongs to the shop database.
 */
@Component
public class Target implements DisposableBean {

    private final HikariDataSource warehouse;
    private final HikariDataSource shopV2;

    Target(CdcProperties properties) {
        var target = properties.target();
        this.warehouse = pool(target, "warehouse");
        createDatabaseIfMissing(JdbcClient.create(warehouse), "shop_v2");
        this.shopV2 = pool(target, "shop_v2");
        Flyway.configure().dataSource(warehouse).locations("classpath:db/warehouse").load().migrate();
        Flyway.configure().dataSource(shopV2).locations("classpath:db/shop_v2").load().migrate();
    }

    public JdbcClient warehouse() {
        return JdbcClient.create(warehouse);
    }

    public JdbcClient shopV2() {
        return JdbcClient.create(shopV2);
    }

    private static HikariDataSource pool(CdcProperties.Target target, String database) {
        var ds = new HikariDataSource();
        ds.setJdbcUrl("jdbc:postgresql://%s:%d/%s".formatted(target.host(), target.port(), database));
        ds.setUsername(target.username());
        ds.setPassword(target.password());
        ds.setMaximumPoolSize(5);
        ds.setPoolName("target-" + database);
        return ds;
    }

    private static void createDatabaseIfMissing(JdbcClient jdbc, String name) {
        boolean exists = jdbc.sql("SELECT EXISTS (SELECT 1 FROM pg_database WHERE datname = :name)")
                .param("name", name).query(Boolean.class).single();
        if (!exists) jdbc.sql("CREATE DATABASE " + name).update();
    }

    @Override
    public void destroy() {
        shopV2.close();
        warehouse.close();
    }
}
