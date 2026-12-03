package com.baf.transferencias.infrastructure.config;

import io.r2dbc.pool.ConnectionPool;
import io.r2dbc.pool.ConnectionPoolConfiguration;
import io.r2dbc.postgresql.PostgresqlConnectionConfiguration;
import io.r2dbc.postgresql.PostgresqlConnectionFactory;
import io.r2dbc.spi.ConnectionFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.r2dbc.connection.R2dbcTransactionManager;
import org.springframework.r2dbc.connection.init.ConnectionFactoryInitializer;
import org.springframework.r2dbc.connection.init.ResourceDatabasePopulator;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.transaction.ReactiveTransactionManager;
import org.springframework.transaction.reactive.TransactionalOperator;

import java.time.Duration;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
class R2dbcConfig {

    @Bean(destroyMethod = "dispose")
    @Primary
    ConnectionPool escrituraPool(DbProperties db) {
        return crearPool("escritura", db.host(), db, db.escritura());
    }

    @Bean(destroyMethod = "dispose")
    ConnectionPool lecturaPool(DbProperties db) {
        String host = db.hostLectura() == null || db.hostLectura().isBlank() ? db.host() : db.hostLectura();
        return crearPool("lectura", host, db, db.lectura());
    }

    @Bean
    DatabaseClient escrituraClient(@Qualifier("escrituraPool") ConnectionFactory cf) {
        return DatabaseClient.create(cf);
    }

    @Bean
    DatabaseClient lecturaClient(@Qualifier("lecturaPool") ConnectionFactory cf) {
        return DatabaseClient.create(cf);
    }

    @Bean
    ReactiveTransactionManager transactionManager(@Qualifier("escrituraPool") ConnectionFactory cf) {
        return new R2dbcTransactionManager(cf);
    }

    @Bean
    TransactionalOperator transactionalOperator(ReactiveTransactionManager tm) {
        return TransactionalOperator.create(tm);
    }

    @Bean
    ConnectionFactoryInitializer inicializadorEsquema(@Qualifier("escrituraPool") ConnectionFactory cf) {
        ConnectionFactoryInitializer inicializador = new ConnectionFactoryInitializer();
        inicializador.setConnectionFactory(cf);
        inicializador.setDatabasePopulator(new ResourceDatabasePopulator(
                new ClassPathResource("schema.sql"), new ClassPathResource("data.sql")));
        return inicializador;
    }

    private static ConnectionPool crearPool(String nombre, String host, DbProperties db, DbProperties.Pool pool) {
        PostgresqlConnectionConfiguration conexion = PostgresqlConnectionConfiguration.builder()
                .host(host)
                .port(db.port())
                .database(db.name())
                .username(db.user())
                .password(db.password())
                .applicationName("transferencias-" + nombre)
                .options(Map.of(
                        "statement_timeout", String.valueOf(pool.statementTimeout().toMillis()),
                        "lock_timeout", String.valueOf(pool.lockTimeout().toMillis())))
                .build();
        return new ConnectionPool(ConnectionPoolConfiguration.builder(new PostgresqlConnectionFactory(conexion))
                .name(nombre)
                .initialSize(Math.min(2, pool.max()))
                .maxSize(pool.max())
                .maxAcquireTime(pool.acquireTimeout())
                .maxIdleTime(Duration.ofMinutes(10))
                .build());
    }
}
