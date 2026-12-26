package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;

import dev.wayleave.Api.Client;
import dev.wayleave.domain.Check;
import dev.wayleave.domain.ObjectRef;
import dev.wayleave.domain.Relationships;
import dev.wayleave.domain.Schema;
import dev.wayleave.domain.SchemaParser;
import dev.wayleave.domain.Subject;
import dev.wayleave.domain.SubjectSet;
import dev.wayleave.relationships.RelationshipStore;
import dev.wayleave.tenants.Revisions;
import dev.wayleave.tenants.State;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * The numbers of ADR-0001: the same questions about the same rows, answered by reading step by step, by reading everything at once
 * and applying the rules in the service, and by a recursive query that is the answer. None of them remembers answers. Run it with {@code ./gradlew :server:benchmark}.
 */
@IntegrationTest
@Tag("benchmark")
class RecursiveSqlBenchmark {

    private static final String SCHEMA = """
            type user {}
            type group { relation member: user | group#member }
            type folder {
              relation parent: folder
              relation viewer: user | group#member
              permission view = viewer + parent->view
            }
            type document {
              relation parent: folder
              relation viewer: user | group#member
              permission view = viewer + parent->view
            }
            """;

    /** Only for this schema, and only possible because nothing in it takes access away. */
    private static final String RECURSIVE = """
            with recursive reached (type, id, relation) as (
                select 'document' collate "C", cast(:id as text) collate "C", 'view' collate "C"
                union
                select next.type, next.id, next.relation
                  from reached s cross join lateral (
                    select r.subject_type, r.subject_id, r.subject_relation from relationship r
                     where r.tenant_id = :tenant and r.object_type = s.type and r.object_id = s.id
                       and r.relation = case s.relation when 'view' then 'viewer' else 'member' end
                       and r.subject_relation <> ''
                       and r.created_revision <= :revision and r.deleted_revision > :revision and r.expires_at > :expired
                    union all
                    select r.subject_type, r.subject_id, 'view' from relationship r
                     where s.relation = 'view' and r.tenant_id = :tenant and r.object_type = s.type
                       and r.object_id = s.id and r.relation = 'parent'
                       and r.created_revision <= :revision and r.deleted_revision > :revision and r.expires_at > :expired
                  ) next (type, id, relation)
            )
            select exists (
                select from reached s
                  join relationship r on r.tenant_id = :tenant and r.object_type = s.type and r.object_id = s.id
                   and r.relation = case s.relation when 'view' then 'viewer' else 'member' end
                   and r.subject_type = 'user' and r.subject_id = :user and r.subject_relation = ''
                   and r.created_revision <= :revision and r.deleted_revision > :revision and r.expires_at > :expired)
            """;

    private static final Check.Limits LIMITS = new Check.Limits(25, 10_000);
    private static final int WARM_UP = 500;
    private static final int RUNS = 500;

    @Autowired
    Api api;

    @Autowired
    RelationshipStore store;

    @Autowired
    Revisions revisions;

    @Autowired
    JdbcClient jdbc;

    @Test
    void compare() {
        Client client = api.tenantWith(SCHEMA);
        long tenant = jdbc.sql("select max(id) from tenant").query(Long.class).single();
        List<String> rows = new ArrayList<>();
        IntStream.range(0, 20_000).forEach(i -> rows.add("group:all#member@user:u" + i));
        // Known to the tenant, but not in a group that may view anything.
        IntStream.range(0, 2_000).forEach(i -> rows.add("group:others#member@user:stranger" + i));
        for (int depth : new int[] {1, 5, 10, 20}) {
            rows.add("folder:d" + depth + "n1#viewer@group:all#member");
            IntStream.rangeClosed(2, depth)
                    .forEach(n -> rows.add("folder:d" + depth + "n" + n + "#parent@folder:d" + depth + "n" + (n - 1)));
            rows.add("document:depth" + depth + "#parent@folder:d" + depth + "n" + depth);
        }
        for (int groups : new int[] {10, 90, 1_000}) {
            IntStream.range(1, groups)
                    .forEach(g -> rows.add("document:groups" + groups + "#viewer@group:empty" + g + "#member"));
            rows.add("document:groups" + groups + "#viewer@group:all#member");
        }
        for (int from = 0; from < rows.size(); from += 500) {
            client.touch(rows.subList(from, Math.min(from + 500, rows.size())).toArray(String[]::new));
        }
        analyze();

        State state = revisions.latest(tenant).state();
        Schema schema = SchemaParser.parse(SCHEMA);
        StringBuilder report = new StringBuilder(
                "question,answer,steps_p50_ms,steps_p95_ms,service_p50_ms,service_p95_ms,sql_p50_ms,sql_p95_ms\n");
        for (String document :
                List.of("depth1", "depth5", "depth10", "depth20", "groups10", "groups90", "groups1000")) {
            for (boolean allowed : new boolean[] {true, false}) {
                // Each way asks about the same users.
                int[] next = new int[3];
                SubjectSet set = new SubjectSet(ObjectRef.parse("document:" + document), "view");
                BooleanSupplier steps = () -> new Check(schema, store.at(tenant, state), LIMITS)
                        .check(set, Subject.parse(user(allowed, next[0]++)))
                        .allowed();
                BooleanSupplier service = () -> {
                    Subject subject = Subject.parse(user(allowed, next[1]++));
                    Relationships known = store.around(tenant, state, schema, set, subject, store.at(tenant, state));
                    return new Check(schema, known, LIMITS).check(set, subject).allowed();
                };
                BooleanSupplier sql = () -> jdbc.sql(RECURSIVE)
                        .param("tenant", tenant)
                        .param("id", document)
                        .param("user", user(allowed, next[2]++).substring("user:".length()))
                        .param("revision", state.revision())
                        .param("expired", state.expired().atOffset(ZoneOffset.UTC))
                        .query(Boolean.class)
                        .single();
                measure(steps, allowed, WARM_UP);
                measure(service, allowed, WARM_UP);
                measure(sql, allowed, WARM_UP);
                double[] stepped = measure(steps, allowed, RUNS);
                double[] walked = measure(service, allowed, RUNS);
                double[] queried = measure(sql, allowed, RUNS);
                report.append(String.format(
                        Locale.ROOT,
                        "%s,%s,%.2f,%.2f,%.2f,%.2f,%.2f,%.2f%n",
                        document,
                        allowed ? "allowed" : "denied",
                        stepped[0],
                        stepped[1],
                        walked[0],
                        walked[1],
                        queried[0],
                        queried[1]));
            }
        }
        System.out.println(report);
    }

    private static String user(boolean known, int n) {
        return known ? "user:u" + n % 20_000 : "user:stranger" + n % 2_000;
    }

    /** The median and the 95th percentile in milliseconds. */
    private static double[] measure(BooleanSupplier question, boolean expected, int runs) {
        long[] times = new long[runs];
        for (int i = 0; i < runs; i++) {
            long begin = System.nanoTime();
            boolean answer = question.getAsBoolean();
            times[i] = System.nanoTime() - begin;
            assertThat(answer).isEqualTo(expected);
        }
        Arrays.sort(times);
        return new double[] {times[runs / 2] / 1e6, times[runs * 95 / 100] / 1e6};
    }

    private static void analyze() {
        var owner = Infrastructure.owner();
        JdbcClient.create(new DriverManagerDataSource(
                        owner.get("WAYLEAVE_DB_URL"),
                        owner.get("WAYLEAVE_DB_OWNER"),
                        owner.get("WAYLEAVE_DB_OWNER_PASSWORD")))
                .sql("vacuum analyze relationship")
                .update();
    }
}
