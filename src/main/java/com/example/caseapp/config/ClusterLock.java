package com.example.caseapp.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;

/**
 * Runs a job on only one pod at a time when several replicas share a PostgreSQL database
 * (PostgreSQL transaction-scoped advisory lock). With H2 (single instance) the job always runs.
 */
@Component
public class ClusterLock {

    private static final Logger log = LoggerFactory.getLogger(ClusterLock.class);

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final boolean postgres;

    public ClusterLock(JdbcTemplate jdbc, TransactionTemplate tx, DataSource dataSource) {
        this.jdbc = jdbc;
        this.tx = tx;
        boolean pg = false;
        try (Connection c = dataSource.getConnection()) {
            pg = c.getMetaData().getDatabaseProductName().toLowerCase().contains("postgres");
        } catch (Exception e) {
            log.warn("Could not detect database type: {}", e.getMessage());
        }
        this.postgres = pg;
    }

    /** Runs {@code job} if this pod obtains the named lock; returns false if another pod holds it. */
    public boolean runExclusively(String name, Runnable job) {
        if (!postgres) {
            job.run();
            return true;
        }
        Boolean ran = tx.execute(status -> {
            Boolean locked = jdbc.queryForObject("select pg_try_advisory_xact_lock(?)", Boolean.class, (long) name.hashCode());
            if (!Boolean.TRUE.equals(locked)) {
                return false;
            }
            job.run();
            return true;
        });
        if (!Boolean.TRUE.equals(ran)) {
            log.debug("Job '{}' skipped: running on another pod", name);
        }
        return Boolean.TRUE.equals(ran);
    }
}
