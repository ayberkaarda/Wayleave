package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.wayleave.Api.Client;
import dev.wayleave.domain.Check;
import dev.wayleave.domain.LimitExceededException;
import dev.wayleave.domain.Place;
import dev.wayleave.domain.Relationships;
import dev.wayleave.domain.Schema;
import dev.wayleave.domain.SchemaParser;
import dev.wayleave.domain.Subject;
import dev.wayleave.domain.SubjectSet;
import dev.wayleave.relationships.RelationshipStore;
import dev.wayleave.tenants.Revisions;
import dev.wayleave.tenants.State;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Reading everything at once must never answer differently from reading step by step. */
@IntegrationTest
class AroundTest {

    private static final String SCHEMA = """
            type user {}
            type group {
              relation member: user | group#member | team#lead
              relation guest: user
              permission everybody = member + guest
            }
            type team {
              relation parent: team
              relation boss: user | group#member
              permission lead = boss + parent->lead
            }
            type folder {
              relation parent: folder
              relation owner: user | team#lead
              relation viewer: user | group#everybody | group#member | folder#view
              relation banned: user | group#member
              permission reader = viewer + owner
              permission view = reader + parent->view + parent->owner
              permission edit = (owner & reader) - banned
            }
            """;

    @Autowired
    Api api;

    @Autowired
    RelationshipStore store;

    @Autowired
    Revisions revisions;

    @Autowired
    JdbcClient jdbc;

    private final Schema schema = SchemaParser.parse(SCHEMA);
    private final Check.Limits limits = new Check.Limits(25, 10_000);

    private long lastTenant() {
        return jdbc.sql("select max(id) from tenant").query(Long.class).single();
    }

    private String answer(Relationships relationships, SubjectSet set, Subject subject) {
        try {
            return new Check(schema, relationships, limits).check(set, subject).allowed() ? "ALLOWED" : "DENIED";
        } catch (LimitExceededException e) {
            return "LIMIT";
        }
    }

    /** For questions that must not need the database any more. */
    private static final Relationships NOTHING = (Relationships) Proxy.newProxyInstance(
            AroundTest.class.getClassLoader(), new Class<?>[] {Relationships.class}, (proxy, method, arguments) -> {
                throw new AssertionError("Asked the database again: " + method.getName());
            });

    @Test
    void answersLikeReadingStepByStep() {
        Set<String> seen = new HashSet<>();
        for (int seed = 0; seed < 8; seed++) {
            Random random = new Random(seed);
            Client client = api.tenantWith(SCHEMA);
            long tenant = lastTenant();
            // Few objects, so there are cycles, detours and several ways to the same set.
            String[] rows =
                    IntStream.range(0, 45).mapToObj(i -> row(random)).distinct().toArray(String[]::new);
            client.touch(rows);
            State before = revisions.latest(tenant).state();
            client.delete(IntStream.range(0, 12).mapToObj(i -> rows[i]).toArray(String[]::new));
            Instant soon = Instant.now().plusMillis(600);
            client.write(Map.of(
                            "changes",
                            IntStream.range(12, 17)
                                    .mapToObj(i -> Map.of(
                                            "operation",
                                            "TOUCH",
                                            "relationship",
                                            rows[i],
                                            "expiresAt",
                                            soon.toString()))
                                    .toList()))
                    .expect(200);
            await().until(() -> Instant.now().isAfter(soon.plusMillis(20)));
            for (State state : List.of(before, revisions.latest(tenant).state())) {
                for (String set : sets()) {
                    SubjectSet question = Subject.parse(set).set().orElseThrow();
                    for (String who : List.of("user:0", "user:1", "user:2", "group:0#member", "team:0#lead")) {
                        Subject subject = Subject.parse(who);
                        Place place = new Place(question.object().type(), question.relation());
                        if (schema.cannotAnswer(place, subject).isPresent()) {
                            continue;
                        }
                        String expected = answer(store.at(tenant, state), question, subject);
                        assertThat(answer(
                                        store.around(tenant, state, schema, question, subject, NOTHING),
                                        question,
                                        subject))
                                .as("seed %s: %s for %s", seed, set, who)
                                .isEqualTo(expected);
                        seen.add(place.member() + " " + expected);
                    }
                }
            }
        }
        assertThat(seen).contains("view ALLOWED", "view DENIED", "edit ALLOWED", "edit DENIED", "lead ALLOWED");
    }

    @Test
    void leavesToTheDatabaseWhatIsTooWide() {
        Client client = api.tenantWith(SCHEMA);
        long tenant = lastTenant();
        client.touch(IntStream.range(0, 400)
                .mapToObj(i -> "folder:wide#viewer@group:g" + i + "#member")
                .toArray(String[]::new));
        client.touch("group:g399#member@user:0");
        State state = revisions.latest(tenant).state();
        Relationships database = store.at(tenant, state);
        SubjectSet view = Subject.parse("folder:wide#view").set().orElseThrow();
        assertThat(store.around(tenant, state, schema, view, Subject.parse("user:0"), database))
                .isSameAs(database);
        assertThat(client.allowed("folder:wide", "view", "user:0")).isTrue();
        assertThat(client.allowed("folder:wide", "view", "user:1")).isFalse();
    }

    /** Ninety groups that name each other: few places, but the same ones are found again and again. */
    @Test
    void readsManyLinksBetweenFewGroupsAtOnce() {
        Client client = api.tenantWith(SCHEMA);
        long tenant = lastTenant();
        client.touch(IntStream.range(0, 450)
                .mapToObj(i -> "group:g" + i % 90 + "#member@group:g" + (i + 1 + i / 90) % 90 + "#member")
                .toArray(String[]::new));
        client.touch("group:g89#member@user:0");
        State state = revisions.latest(tenant).state();
        Relationships database = store.at(tenant, state);
        SubjectSet start = Subject.parse("group:g0#member").set().orElseThrow();
        assertThat(store.around(tenant, state, schema, start, Subject.parse("user:1"), database))
                .isNotSameAs(database);
        assertThat(client.allowed("group:g0", "member", "user:0")).isTrue();
        assertThat(client.allowed("group:g0", "member", "user:1")).isFalse();
    }

    /** Within the limits of the parser, but far too much to look at on each check. */
    @Test
    void leavesHugeRulesToTheDatabase() {
        String permissions = IntStream.range(0, 90)
                .mapToObj(i -> "permission p" + i + " = r" + i % 9 + " + parent->p" + (i + 1) % 90 + " + parent->p"
                        + (i + 2) % 90 + " + p" + (i + 1) % 90)
                .collect(Collectors.joining("\n"));
        String relations =
                IntStream.range(0, 9).mapToObj(i -> "relation r" + i + ": user").collect(Collectors.joining("\n"));
        String huge = "type user {} type folder { relation parent: folder\n" + relations + "\n" + permissions + "}";
        assertThat(SchemaParser.parse(huge).steps(new Place("folder", "p0"))).isEmpty();
        Client client = api.tenantWith(huge);
        client.touch("folder:a#r5@user:0");
        assertThat(client.allowed("folder:a", "p0", "user:0")).isTrue();
        assertThat(client.allowed("folder:a", "p0", "user:1")).isFalse();
    }

    private static List<String> sets() {
        return IntStream.range(0, 4)
                .boxed()
                .flatMap(i -> List.of(
                        "folder:" + i + "#view",
                        "folder:" + i + "#edit",
                        "folder:" + i + "#viewer",
                        "group:" + i + "#everybody",
                        "team:" + i + "#lead")
                        .stream())
                .toList();
    }

    private static String row(Random random) {
        String object = random.nextInt(4) + "#";
        String named = String.valueOf(random.nextInt(4));
        String user = "@user:" + random.nextInt(3);
        return switch (random.nextInt(14)) {
            case 0 -> "group:" + object + "member" + user;
            case 1 -> "group:" + object + "member@group:" + named + "#member";
            case 2 -> "group:" + object + "member@team:" + named + "#lead";
            case 3 -> "group:" + object + "guest" + user;
            case 4 -> "team:" + object + "parent@team:" + named;
            case 5 -> "team:" + object + "boss" + user;
            case 6 -> "team:" + object + "boss@group:" + named + "#member";
            case 7 -> "folder:" + object + "parent@folder:" + named;
            case 8 -> "folder:" + object + "owner" + user;
            case 9 -> "folder:" + object + "owner@team:" + named + "#lead";
            case 10 -> "folder:" + object + "viewer@group:" + named + "#everybody";
            case 11 -> "folder:" + object + "viewer@folder:" + named + "#view";
            case 12 -> "folder:" + object + "banned@group:" + named + "#member";
            default -> "folder:" + object + "viewer" + user;
        };
    }
}
