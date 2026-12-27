package dev.wayleave.checks;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import dev.wayleave.domain.Candidates;
import dev.wayleave.domain.Check;
import dev.wayleave.domain.Expand;
import dev.wayleave.domain.Explanation;
import dev.wayleave.domain.Place;
import dev.wayleave.domain.Relationships;
import dev.wayleave.domain.Schema;
import dev.wayleave.domain.Subject;
import dev.wayleave.domain.SubjectSet;
import dev.wayleave.domain.SubjectTree;
import dev.wayleave.relationships.RelationshipStore;
import dev.wayleave.schemas.Schemas;
import dev.wayleave.tenants.Revisions;
import dev.wayleave.tenants.State;
import dev.wayleave.web.ApiException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.util.HashMap;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Answers questions about one committed state. What such a state contains never changes, so an answer about it is never
 * out of date and is kept until there is no more room.
 */
@Service
class Evaluation {

    private record Question(long tenant, State state, SubjectSet set, Subject subject) {

        int weight() {
            return 400 + 2 * (set.toString().length() + subject.toString().length());
        }
    }

    private final Schemas schemas;
    private final RelationshipStore store;
    private final Revisions revisions;
    private final CheckProperties properties;
    private final Cache<Question, Explanation> answers;
    private final ObservationRegistry observations;
    private final Counter fromMemory;
    private final Counter shared;
    private final Counter evaluated;
    private final Map<Question, CompletableFuture<Explanation>> running = new ConcurrentHashMap<>();

    Evaluation(
            Schemas schemas,
            RelationshipStore store,
            Revisions revisions,
            CheckProperties properties,
            MeterRegistry metrics,
            ObservationRegistry observations) {
        this.schemas = schemas;
        this.store = store;
        this.revisions = revisions;
        this.properties = properties;
        this.observations = observations;
        this.fromMemory = answered(metrics, "memory");
        this.shared = answered(metrics, "shared");
        this.evaluated = answered(metrics, "evaluated");
        this.answers = CaffeineCacheMetrics.monitor(
                metrics,
                Caffeine.newBuilder()
                        .maximumWeight(properties.cacheSize().toBytes())
                        .weigher((Question question, Explanation answer) -> question.weight() + answer.weight())
                        .recordStats()
                        .build(),
                "answers");
    }

    private static Counter answered(MeterRegistry metrics, String source) {
        return Counter.builder("wayleave.checks")
                .description("Checks by where the answer came from, with those that lists needed")
                .tag("source", source)
                .register(metrics);
    }

    /** The same question at the same moment is worked out once. */
    Explanation check(long tenant, State state, SubjectSet set, Subject subject) {
        Question question = new Question(tenant, state, set, subject);
        Explanation known = answers.getIfPresent(question);
        if (known != null) {
            fromMemory.increment();
            return known;
        }
        CompletableFuture<Explanation> mine = new CompletableFuture<>();
        CompletableFuture<Explanation> other = running.putIfAbsent(question, mine);
        if (other != null) {
            Explanation answer = join(other);
            shared.increment();
            return answer;
        }
        try {
            mine.complete(Observation.createNotStarted("wayleave.evaluation", observations)
                    .observe(() -> evaluate(question)));
            evaluated.increment();
        } catch (Throwable e) {
            mine.completeExceptionally(e);
        } finally {
            running.remove(question);
        }
        return join(mine);
    }

    private static Explanation join(CompletableFuture<Explanation> future) {
        try {
            return future.join();
        } catch (CompletionException e) {
            switch (e.getCause()) {
                case RuntimeException cause -> throw cause;
                case Error cause -> throw cause;
                case null, default -> throw e;
            }
        }
    }

    private Explanation evaluate(Question question) {
        Schema schema = schemas.atCommitted(question.tenant(), question.state().revision());
        Found found = new Found(question);
        Explanation answer = new Check(
                        schema,
                        around(schema, question.tenant(), question.state(), question.set(), question.subject()),
                        properties.limits())
                .check(question.set(), question.subject(), found);
        requireComplete(question.tenant(), question.state());
        found.share();
        return answer;
    }

    /**
     * What a schema answers about these relationships, which must fit it. Uses no earlier answers and keeps none: they
     * can reach further than one check may, so two schemas could not be compared.
     */
    Explanation checkWith(Schema schema, long tenant, State state, SubjectSet set, Subject subject) {
        try {
            return new Check(schema, around(schema, tenant, state, set, subject), properties.limits())
                    .check(set, subject);
        } finally {
            // Also if a limit was reached: with all relationships the answer may have been found before.
            requireComplete(tenant, state);
        }
    }

    private Relationships around(Schema schema, long tenant, State state, SubjectSet set, Subject subject) {
        return store.around(tenant, state, schema, set, subject, store.at(tenant, state));
    }

    SubjectTree expand(long tenant, State state, SubjectSet set) {
        SubjectTree tree = Expand.expand(
                schemas.atCommitted(tenant, state.revision()), store.at(tenant, state), properties.limits(), set);
        requireComplete(tenant, state);
        return tree;
    }

    NavigableSet<String> resources(long tenant, State state, Place wanted, Subject subject) {
        NavigableSet<String> found = Candidates.resources(
                schemas.atCommitted(tenant, state.revision()),
                store.at(tenant, state),
                properties.limits(),
                wanted,
                subject);
        requireComplete(tenant, state);
        return found;
    }

    NavigableSet<String> subjects(long tenant, State state, SubjectSet resource, String type) {
        NavigableSet<String> found = Candidates.subjects(
                schemas.atCommitted(tenant, state.revision()),
                store.at(tenant, state),
                properties.limits(),
                resource,
                type);
        requireComplete(tenant, state);
        return found;
    }

    /**
     * Relationships that only old states contain are deleted some day. If that has reached this state while it was read,
     * something may have been missing, and what was missing may have been the reason for a "no".
     */
    private void requireComplete(long tenant, State state) {
        if (!revisions.isReadable(tenant, state.revision())) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE, "state_expired", "The check took too long. Send it again.");
        }
    }

    /** Uses answers of earlier checks at once, and shares new ones only after the state has proven to be complete. */
    private final class Found implements Check.Memory {

        private final Question question;
        private final Map<Question, Explanation> certain = new HashMap<>();

        Found(Question question) {
            this.question = question;
        }

        @Override
        public Optional<Explanation> find(SubjectSet set) {
            return Optional.ofNullable(answers.getIfPresent(about(set)));
        }

        @Override
        public void keep(SubjectSet set, Explanation answer) {
            certain.put(about(set), answer);
        }

        void share() {
            answers.putAll(certain);
        }

        private Question about(SubjectSet set) {
            return new Question(question.tenant(), question.state(), set, question.subject());
        }
    }
}
