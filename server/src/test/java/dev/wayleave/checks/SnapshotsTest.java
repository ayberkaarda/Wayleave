package dev.wayleave.checks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.wayleave.Api;
import dev.wayleave.IntegrationTest;
import dev.wayleave.checks.Consistency.Mode;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.Caller.Latest;
import dev.wayleave.tenants.ConsistencyToken;
import dev.wayleave.tenants.Role;
import dev.wayleave.tenants.State;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Requests whose key was looked up long before the rest of them arrived. */
@IntegrationTest
class SnapshotsTest {

    private static final Consistency FAST = new Consistency(Mode.MINIMIZE_LATENCY, null);

    @Autowired
    Api api;

    @Autowired
    Snapshots snapshots;

    @Autowired
    JdbcClient jdbc;

    private long tenant;
    private long current;

    @BeforeEach
    void write() {
        current = api.documents().touch("document:a#viewer@user:anna");
        tenant = jdbc.sql("select max(id) from tenant").query(Long.class).single();
    }

    private Caller caller(long revision, Duration ago) {
        return new Caller(
                tenant,
                "key",
                Role.READER,
                new Latest(new State(revision, Instant.EPOCH), System.nanoTime() - ago.toNanos()));
    }

    @Test
    void aSlowRequestDoesNotUseTheStateOfItsBeginning() {
        Caller slow = caller(current - 1, Duration.ofSeconds(60));
        assertThat(snapshots.choose(slow, Consistency.DEFAULT).revision()).isEqualTo(current);
        assertThat(snapshots.choose(slow, FAST).revision()).isEqualTo(current);
        // An ordinary one does not ask again.
        assertThat(snapshots
                        .choose(caller(current - 1, Duration.ZERO), Consistency.DEFAULT)
                        .revision())
                .isEqualTo(current - 1);
    }

    @Test
    void aTokenOfAWriteThatEndedDuringTheRequestIsValid() {
        Caller caller = caller(current - 1, Duration.ZERO);
        assertThat(snapshots.choose(caller, atLeast(current)).revision()).isEqualTo(current);
        assertThatThrownBy(() -> snapshots.choose(caller, atLeast(current + 1))).hasMessageContaining("does not exist");
    }

    private Consistency atLeast(long revision) {
        return new Consistency(Mode.AT_LEAST, ConsistencyToken.of(tenant, revision));
    }
}
