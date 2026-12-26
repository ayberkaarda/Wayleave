package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;

import dev.wayleave.Api.Client;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

@IntegrationTest
class OutageTest {

    @Autowired
    Api api;

    /** The key is still found, but the check cannot finish its last query in time. */
    @Test
    void aDatabaseThatDoesNotAnswerIsNeverAnAnswer() throws Exception {
        Client client = api.documents();
        client.touch("document:a#viewer@user:anna");
        var owner = new DriverManagerDataSource(Infrastructure.database().getJdbcUrl(), "postgres", "superuser");
        try (var connection = owner.getConnection();
                var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("lock table horizon in access exclusive mode");
            assertThat(client.check("document:a", "viewer", "user:anna").problem(503))
                    .isEqualTo("busy");
            JdbcClient admin = JdbcClient.create(owner);
            // Now the server ends the connection in the middle of the check.
            Thread killer = Thread.startVirtualThread(() -> {
                while (admin.sql("""
                                select count(pg_terminate_backend(pid)) from pg_stat_activity
                                 where usename = 'wayleave_app' and wait_event_type = 'Lock'
                                """).query(Long.class).single() == 0) {
                    Thread.onSpinWait();
                }
            });
            assertThat(client.check("document:a", "viewer", "user:anna").problem(503))
                    .isEqualTo("unavailable");
            killer.join();
            connection.rollback();
        }
        assertThat(client.allowed("document:a", "viewer", "user:anna")).isTrue();
    }
}
