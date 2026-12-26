package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.wayleave.Api.Client;
import dev.wayleave.Api.Response;
import dev.wayleave.relationships.HistoryCleanUp;
import jakarta.servlet.Filter;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
class ConsistencyTest {

    private static final Map<String, String> FULL = Map.of("mode", "FULL");
    private static final Map<String, String> FAST = Map.of("mode", "MINIMIZE_LATENCY");

    @Autowired
    Api api;

    @Autowired
    HistoryCleanUp cleanUp;

    private static Map<String, String> atLeast(String token) {
        return Map.of("mode", "AT_LEAST", "token", token);
    }

    private static boolean allowed(Response response) {
        return response.expect(200).body().required("allowed").asBoolean();
    }

    private static long revision(Response response) {
        return response.expect(200).body().required("revision").asLong();
    }

    /** A second instance with memory of its own. */
    private static WebApplicationContext secondInstance() {
        var database = Infrastructure.database();
        return (WebApplicationContext) new SpringApplicationBuilder(WayleaveApplication.class)
                .run(
                        "--server.port=0",
                        "--management.server.port=0",
                        "--spring.datasource.url=" + database.getJdbcUrl(),
                        "--spring.datasource.username=wayleave_app",
                        "--spring.datasource.password=app",
                        "--spring.datasource.hikari.maximum-pool-size=5",
                        "--spring.jmx.enabled=false");
    }

    /** The "new enemy": access that was taken away must not come back from anybody's memory. */
    @Test
    void aCheckWithTheTokenOfARevocationNeverAllowsOnAnyInstance() throws Exception {
        try (var context = (org.springframework.context.ConfigurableApplicationContext) secondInstance()) {
            DefaultMockMvcBuilder second = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context)
                    .addFilters(context.getBean("springSecurityFilterChain", Filter.class));
            Client one = api.documents();
            Client two = one.on(new Api(second.build(), context.getBean(JsonMapper.class)));
            AtomicBoolean done = new AtomicBoolean();
            try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
                // Other writes all the time, so the revision moves on between any two steps.
                Future<?> noise = threads.submit(() -> {
                    for (int i = 0; !done.get(); i++) {
                        one.touch("document:noise#viewer@user:u" + i % 50);
                    }
                });
                try {
                    for (int round = 0; round < 60; round++) {
                        String document = "document:d" + round;
                        String viewer = document + "#viewer@user:anna";
                        String granted = one.changed("TOUCH", viewer);
                        // Both instances know now that Anna may view it.
                        assertThat(allowed(one.check(document, "viewer", "user:anna", atLeast(granted))))
                                .isTrue();
                        assertThat(allowed(two.check(document, "viewer", "user:anna", atLeast(granted))))
                                .isTrue();
                        String revoked = one.changed("DELETE", viewer);
                        List<Callable<Boolean>> checks = new ArrayList<>();
                        for (Client client : List.of(one, two)) {
                            checks.add(() -> allowed(client.check(document, "viewer", "user:anna", atLeast(revoked))));
                            checks.add(() -> allowed(client.check(document, "viewer", "user:anna", FULL)));
                            checks.add(() -> client.allowed(document, "viewer", "user:anna"));
                        }
                        assertThat(Parallel.run(checks)).as("round %d", round).containsOnly(false);
                    }
                } finally {
                    done.set(true);
                }
                noise.get();
            }
        }
    }

    @Test
    void fastChecksShareAStateForAFewSeconds() {
        Client client = api.documents();
        client.touch("document:a#viewer@user:anna");
        Response before = client.check("document:a", "viewer", "user:anna", FAST);
        assertThat(allowed(before)).isTrue();
        String revoked = client.changed("DELETE", "document:a#viewer@user:anna");
        Response after = client.check("document:a", "viewer", "user:anna", FAST);
        assertThat(revision(after)).isEqualTo(revision(before));
        // Its own token names the same state.
        assertThat(after.text("token")).isEqualTo(before.text("token"));
        // A token is a lower limit. It also moves the state that the others share.
        assertThat(allowed(client.check("document:a", "viewer", "user:anna", atLeast(revoked))))
                .isFalse();
        assertThat(allowed(client.check("document:a", "viewer", "user:anna", FAST)))
                .isFalse();
        client.touch("document:a#viewer@user:anna");
        // Without any token the change is seen after the longest allowed time, which is five seconds.
        await().atMost(Duration.ofSeconds(6))
                .until(() -> allowed(client.check("document:a", "viewer", "user:anna", FAST)));
    }

    @Test
    void aTokenIsOnlyGoodForItsTenantAndForWhatExists() {
        Client client = api.documents();
        String token = client.changed("TOUCH", "document:a#viewer@user:anna");
        assertThat(token).startsWith("wt_");
        Client other = api.documents();
        other.touch("document:a#viewer@user:anna", "document:b#viewer@user:anna");
        for (String wrong : List.of("", "wt_", "wt_???", "nonsense", token + "AAAA", token.substring(3))) {
            assertThat(client.check("document:a", "viewer", "user:anna", atLeast(wrong))
                            .problem(400))
                    .as(wrong)
                    .isEqualTo("invalid_token");
        }
        assertThat(other.check("document:a", "viewer", "user:anna", atLeast(token))
                        .problem(400))
                .isEqualTo("invalid_token");
        for (Map<String, String> wrong : List.of(
                Map.of("mode", "AT_LEAST"),
                Map.of("mode", "FULL", "token", token),
                Map.of("mode", "SOMETIMES"),
                Map.of("token", token))) {
            client.check("document:a", "viewer", "user:anna", wrong).expect(400);
        }
    }

    /** Twenty requests wait for the table, but only one query does. */
    @Test
    void theSameQuestionAtTheSameMomentIsWorkedOutOnce() throws Exception {
        Client client = api.documents();
        client.touch("document:a#viewer@user:anna");
        var owner = new DriverManagerDataSource(Infrastructure.database().getJdbcUrl(), "postgres", "superuser");
        JdbcClient admin = JdbcClient.create(owner);
        try (var connection = owner.getConnection();
                var statement = connection.createStatement();
                var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            connection.setAutoCommit(false);
            statement.execute("lock table horizon in access exclusive mode");
            List<Future<Boolean>> answers = IntStream.range(0, 20)
                    .mapToObj(i -> threads.submit(() -> client.allowed("document:a", "viewer", "user:anna")))
                    .toList();
            await().until(() -> waiting(admin) > 0);
            // Long enough for the others to arrive, and far below the lock timeout of the service.
            Thread.sleep(500);
            assertThat(waiting(admin)).isEqualTo(1);
            connection.rollback();
            for (Future<Boolean> answer : answers) {
                assertThat(answer.get()).isTrue();
            }
        }
    }

    private static long waiting(JdbcClient admin) {
        return admin.sql("""
                        select count(*) from pg_stat_activity where usename = 'wayleave_app' and wait_event_type = 'Lock'
                        """).query(Long.class).single();
    }

    /**
     * The state that is asked about contains a ban whose row is already deleted. Reading on as if nothing was missing
     * would let Anna in.
     */
    @Test
    void aStateThatWasCleanedUpIsAnErrorAndNotAnAnswer() {
        Client client = api.tenant();
        client.schema("""
                type user {}
                type document { relation viewer: user relation banned: user permission view = viewer - banned }
                """).expect(200);
        client.touch("document:a#viewer@user:anna", "document:a#banned@user:anna");
        // Another question makes the fast checks share this state.
        long shared = revision(client.check("document:b", "view", "user:anna", FAST));
        client.delete("document:a#banned@user:anna");
        assertThat(cleanUp.run(Duration.ZERO)).isPositive();
        assertThat(client.check("document:a", "view", "user:anna", FAST).problem(503))
                .isEqualTo("state_expired");
        assertThat(client.send(
                                HttpMethod.POST,
                                "/v1/expand",
                                Map.of("resource", "document:a", "permission", "view", "consistency", FAST))
                        .problem(503))
                .isEqualTo("state_expired");
        // What was found out while the state was complete is still true, and the latest state is not affected.
        assertThat(revision(client.check("document:b", "view", "user:anna", FAST)))
                .isEqualTo(shared);
        assertThat(client.allowed("document:a", "view", "user:anna")).isTrue();
    }

    /** A tenant that somebody holds must not keep the rows of all others. */
    @Test
    void cleaningUpGoesOnWithoutATenantThatIsHeld() throws Exception {
        api.documents();
        var superuser = new DriverManagerDataSource(Infrastructure.database().getJdbcUrl(), "postgres", "superuser");
        long held = JdbcClient.create(superuser)
                .sql("select max(id) from tenant")
                .query(Long.class)
                .single();
        Client other = api.documents();
        other.touch("document:a#viewer@user:anna");
        other.delete("document:a#viewer@user:anna");
        try (Connection connection = superuser.getConnection();
                Statement holder = connection.createStatement()) {
            connection.setAutoCommit(false);
            holder.execute("select from tenant where id = " + held + " for update");
            cleanUp.run(Duration.ZERO);
        }
        assertThat(JdbcClient.create(superuser)
                        .sql("select count(*) from relationship where tenant_id = (select max(id) from tenant)")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    /** More old revisions than one step looks at, and newer ones that must stay. */
    @Test
    void cleaningUpCatchesUpAfterManyWrites() {
        api.documents();
        var superuser = new DriverManagerDataSource(Infrastructure.database().getJdbcUrl(), "postgres", "superuser");
        JdbcClient admin = JdbcClient.create(superuser);
        long tenant = admin.sql("select max(id) from tenant").query(Long.class).single();
        // Writing them one by one would take long, so the triggers are left out.
        admin.sql("""
                        set session_replication_role = replica;
                        insert into revision (tenant_id, revision, created_at)
                        select %1$d, i, now() - case when i <= 12000 then interval '2 hours' else interval '1 minute' end
                          from generate_series(2, 12100) i;
                        update tenant set revision = 12100 where id = %1$d
                        """.formatted(tenant)).update();
        cleanUp.run(Duration.ofHours(1));
        assertThat(admin.sql(
                                "select min(revision) || '-' || max(revision) || ':' || count(*) from revision where tenant_id = ?")
                        .param(tenant)
                        .query(String.class)
                        .single())
                .isEqualTo("12000-12100:101");
    }

    @Test
    void cleaningUpKeepsWhatExistsAndForgetsTheRest() {
        Client client = api.documents();
        client.touch("document:a#viewer@user:anna", "document:a#viewer@user:ben");
        String old = client.changed("DELETE", "document:a#viewer@user:ben");
        client.touch("document:b#viewer@user:ben");
        JdbcClient admin = JdbcClient.create(
                new DriverManagerDataSource(Infrastructure.database().getJdbcUrl(), "postgres", "superuser"));
        String rows = "select count(*) from relationship where tenant_id = (select max(id) from tenant)";
        cleanUp.run(Duration.ofHours(1));
        assertThat(admin.sql(rows).query(Integer.class).single()).isEqualTo(3);
        cleanUp.run(Duration.ZERO);
        assertThat(admin.sql(rows).query(Integer.class).single()).isEqualTo(2);
        assertThat(admin.sql("select count(*) from revision where tenant_id = (select max(id) from tenant)")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        // A token never gets too old, because it only asks for something at least as new.
        assertThat(allowed(client.check("document:a", "viewer", "user:anna", atLeast(old))))
                .isTrue();
        assertThat(allowed(client.check("document:a", "viewer", "user:ben", atLeast(old))))
                .isFalse();
        assertThat(client.allowed("document:b", "viewer", "user:ben")).isTrue();
    }
}
