package dev.wayleave.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.wayleave.domain.Check.Limits;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.ShrinkingMode;
import net.jqwik.api.statistics.Statistics;

/** Compares {@link Check} with {@link ReferenceEvaluator} on random schemas and relationships, most of them cyclic. */
class RandomSchemaTest {

    private static final List<String> RELATIONS = List.of("r1", "r2", "up");
    private static final List<String> PERMISSIONS = List.of("p1", "p2", "p3", "p4");
    private static final List<String> TYPES = List.of("a", "b");

    @Property(tries = 10_000, shrinking = ShrinkingMode.OFF)
    void everyAnswerIsTheSame(@ForAll long seed) {
        Random random = new Random(seed);
        String text = schema(random);
        Schema schema = accepted(text);
        while (schema == null) {
            text = schema(random);
            schema = accepted(text);
        }
        List<Relationship> all = relationships(random, schema);
        Set<ObjectRef> objects = new HashSet<>();
        for (int i = 1; i <= 3; i++) {
            objects.add(new ObjectRef("user", "u" + i));
            for (String type : TYPES) {
                objects.add(new ObjectRef(type, "o" + i));
            }
        }
        ReferenceEvaluator reference = new ReferenceEvaluator(schema, all, objects);
        Check check = new Check(schema, new InMemory(all), new Limits(1_000, 1_000_000));
        int allowed = 0;
        for (ObjectRef object : objects) {
            for (String member : schema.types().get(object.type()).keySet()) {
                SubjectSet set = new SubjectSet(object, member);
                for (int i = 1; i <= 3; i++) {
                    ObjectRef user = new ObjectRef("user", "u" + i);
                    Explanation why = check.check(set, new Subject.One(user));
                    assertThat(why.allowed())
                            .as("seed %d: %s@%s in%n%s%n%s", seed, set, user, text, all)
                            .isEqualTo(reference.contains(set, user));
                    assertThat(all).containsAll(why.path());
                    allowed += why.allowed() ? 1 : 0;
                }
            }
        }
        rememberedAnswersChangeNothing(random, schema, all, reference, List.copyOf(objects));
        listsNameEverybodyAndNobodyElse(schema, all, check, reference, List.copyOf(objects));
        smallLimitsNeverChangeAnAnswer(random, schema, all, reference, List.copyOf(objects));
        everybodyInAnAllowedGroupIsAllowed(random, schema, check, reference, List.copyOf(objects));
        Statistics.collect(
                allowed > 0 ? "some access" : "no access", text.contains(" - ") ? "with exclusion" : "without");
    }

    private static void rememberedAnswersChangeNothing(
            Random random,
            Schema schema,
            List<Relationship> all,
            ReferenceEvaluator reference,
            List<ObjectRef> objects) {
        ObjectRef user = new ObjectRef("user", "u" + (1 + random.nextInt(3)));
        Map<SubjectSet, Explanation> kept = new HashMap<>();
        Check.Memory memory = new Check.Memory() {
            @Override
            public Optional<Explanation> find(SubjectSet set) {
                return Optional.ofNullable(kept.get(set));
            }

            @Override
            public void keep(SubjectSet set, Explanation certain) {
                kept.put(set, certain);
            }
        };
        for (int i = 0; i < 30; i++) {
            SubjectSet set = anySet(random, schema, objects);
            Limits limits = random.nextBoolean() ? new Limits(1_000, 1_000_000) : new Limits(3, 12);
            try {
                assertThat(new Check(schema, new InMemory(all), limits)
                                .check(set, new Subject.One(user), memory)
                                .allowed())
                        .as("%s@%s in %s", set, user, all)
                        .isEqualTo(reference.contains(set, user));
            } catch (LimitExceededException e) {
                assertThat(limits.depth()).isEqualTo(3);
            }
        }
        kept.forEach((set, answer) -> assertThat(answer.allowed())
                .as("%s@%s in %s", set, user, all)
                .isEqualTo(reference.contains(set, user)));
    }

    private static void listsNameEverybodyAndNobodyElse(
            Schema schema, List<Relationship> all, Check check, ReferenceEvaluator reference, List<ObjectRef> objects) {
        Limits limits = new Limits(1_000, 1_000_000);
        Relationships state = new InMemory(all);
        for (String type : TYPES) {
            for (String member : schema.types().get(type).keySet()) {
                Place place = new Place(type, member);
                boolean exact = schema.isUnconditional(place);
                for (ObjectRef user : objects) {
                    if (!user.type().equals("user")) {
                        continue;
                    }
                    Subject subject = new Subject.One(user);
                    Set<String> listed = new HashSet<>(Candidates.resources(schema, state, limits, place, subject));
                    if (!exact) {
                        listed.removeIf(id -> !check.check(new SubjectSet(new ObjectRef(type, id), member), subject)
                                .allowed());
                    }
                    assertThat(listed)
                            .as("%s for %s in %s", place, user, all)
                            .isEqualTo(
                                    ids(objects, type, one -> reference.contains(new SubjectSet(one, member), user)));
                }
                for (ObjectRef object : objects) {
                    if (!object.type().equals(type)) {
                        continue;
                    }
                    SubjectSet set = new SubjectSet(object, member);
                    Set<String> listed = new HashSet<>(Candidates.subjects(schema, state, limits, set, "user"));
                    if (!exact) {
                        listed.removeIf(id -> !check.check(set, new Subject.One(new ObjectRef("user", id)))
                                .allowed());
                    }
                    assertThat(listed)
                            .as("users in %s in %s", set, all)
                            .isEqualTo(ids(objects, "user", one -> reference.contains(set, one)));
                }
                Statistics.label("lists").collect(exact ? "exact" : "checked");
            }
        }
        // Everybody in a group as the subject.
        for (ObjectRef object : objects) {
            for (String member : schema.types().get(object.type()).keySet()) {
                Subject group = new Subject.Everybody(new SubjectSet(object, member));
                Place place = new Place("a", "p1");
                if (schema.cannotAnswer(place, group).isPresent()) {
                    continue;
                }
                Set<String> listed = new HashSet<>(Candidates.resources(schema, state, limits, place, group));
                if (!schema.isUnconditional(place)) {
                    listed.removeIf(id -> !check.check(new SubjectSet(new ObjectRef("a", id), "p1"), group)
                            .allowed());
                }
                assertThat(listed)
                        .isEqualTo(ids(
                                objects,
                                "a",
                                one -> check.check(new SubjectSet(one, "p1"), group)
                                        .allowed()));
            }
        }
    }

    private static Set<String> ids(List<ObjectRef> objects, String type, Predicate<ObjectRef> wanted) {
        return objects.stream()
                .filter(one -> one.type().equals(type) && wanted.test(one))
                .map(ObjectRef::id)
                .collect(Collectors.toSet());
    }

    private static void smallLimitsNeverChangeAnAnswer(
            Random random,
            Schema schema,
            List<Relationship> all,
            ReferenceEvaluator reference,
            List<ObjectRef> objects) {
        for (int i = 0; i < 30; i++) {
            Limits limits = new Limits(1 + random.nextInt(5), 1 + random.nextInt(25));
            SubjectSet set = anySet(random, schema, objects);
            ObjectRef user = new ObjectRef("user", "u" + (1 + random.nextInt(3)));
            String outcome;
            try {
                boolean allowed = new Check(schema, new InMemory(all), limits)
                        .check(set, new Subject.One(user))
                        .allowed();
                assertThat(allowed)
                        .as("%s: %s@%s in %s", limits, set, user, all)
                        .isEqualTo(reference.contains(set, user));
                outcome = "answer";
            } catch (LimitExceededException e) {
                outcome = "limit";
            }
            Statistics.label("small limits").collect(outcome);
        }
    }

    private static void everybodyInAnAllowedGroupIsAllowed(
            Random random, Schema schema, Check check, ReferenceEvaluator reference, List<ObjectRef> objects) {
        for (int i = 0; i < 30; i++) {
            SubjectSet set = anySet(random, schema, objects);
            SubjectSet group = anySet(random, schema, objects);
            Subject subject = new Subject.Everybody(group);
            if (set.equals(group) || schema.cannotAnswer(Place.of(set), subject).isPresent()) {
                continue;
            }
            boolean allowed = check.check(set, subject).allowed();
            for (ObjectRef one : objects) {
                if (allowed && reference.contains(group, one)) {
                    assertThat(reference.contains(set, one))
                            .as("%s is in %s, which is in %s", one, group, set)
                            .isTrue();
                }
            }
            Statistics.label("groups").collect(allowed ? "allowed" : "denied");
        }
    }

    private static SubjectSet anySet(Random random, Schema schema, List<ObjectRef> objects) {
        ObjectRef object = pick(random, objects);
        while (schema.types().get(object.type()).isEmpty()) {
            object = pick(random, objects);
        }
        return new SubjectSet(
                object,
                pick(random, List.copyOf(schema.types().get(object.type()).keySet())));
    }

    /** Null if an exclusion depends on itself. Nothing else can be wrong with these schemas. */
    private static Schema accepted(String text) {
        try {
            return SchemaParser.parse(text);
        } catch (SchemaException e) {
            assertThat(e.problems())
                    .allSatisfy(problem -> assertThat(problem.message()).contains("depends on"));
            return null;
        }
    }

    private static String schema(Random random) {
        StringBuilder text = new StringBuilder("type user {}\n");
        for (String type : TYPES) {
            text.append("type ").append(type).append(" {\n");
            for (String relation : List.of("r1", "r2")) {
                text.append("  relation ").append(relation).append(": user");
                for (int i = random.nextInt(3); i > 0; i--) {
                    text.append(" | ").append(pick(random, TYPES)).append("#");
                    text.append(random.nextBoolean() ? pick(random, RELATIONS) : pick(random, PERMISSIONS));
                }
                text.append("\n");
            }
            text.append("  relation up: a | b\n");
            for (String permission : PERMISSIONS) {
                text.append("  permission ").append(permission).append(" = ");
                text.append(expression(random, 2)).append("\n");
            }
            text.append("}\n");
        }
        return text.toString();
    }

    private static String expression(Random random, int nesting) {
        if (nesting == 0 || random.nextInt(3) == 0) {
            String member = random.nextBoolean() ? pick(random, RELATIONS) : pick(random, PERMISSIONS);
            return random.nextInt(3) == 0 ? "up->" + member : member;
        }
        String operator = pick(random, List.of(" + ", " + ", " & ", " - "));
        List<String> parts = new ArrayList<>();
        for (int i = 2 + random.nextInt(2); i > 0; i--) {
            parts.add("(" + expression(random, nesting - 1) + ")");
        }
        return String.join(operator, parts);
    }

    private static List<Relationship> relationships(Random random, Schema schema) {
        Set<Relationship> all = new HashSet<>();
        for (int i = random.nextInt(25); i > 0; i--) {
            ObjectRef object = new ObjectRef(pick(random, TYPES), "o" + (1 + random.nextInt(3)));
            String name = pick(random, RELATIONS);
            Schema.Relation relation =
                    (Schema.Relation) schema.types().get(object.type()).get(name);
            Schema.Accepted accepted = pick(random, relation.accepted());
            ObjectRef subject = new ObjectRef(
                    accepted.type(), (accepted.type().equals("user") ? "u" : "o") + (1 + random.nextInt(3)));
            all.add(new Relationship(
                    new SubjectSet(object, name),
                    accepted.member()
                            .<Subject>map(member -> new Subject.Everybody(new SubjectSet(subject, member)))
                            .orElseGet(() -> new Subject.One(subject))));
        }
        return List.copyOf(all);
    }

    private static <T> T pick(Random random, List<T> from) {
        return from.get(random.nextInt(from.size()));
    }
}
