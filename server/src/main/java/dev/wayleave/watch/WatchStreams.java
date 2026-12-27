package dev.wayleave.watch;

import dev.wayleave.tenants.ApiKeys;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.ConsistencyToken;
import dev.wayleave.tenants.Revisions;
import dev.wayleave.tenants.State;
import dev.wayleave.web.ApiException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * Follows the writes of tenants for as long as somebody listens. A stream may end at any time, for example when the
 * database is away. The client goes on from the last position that it has seen.
 */
@Component
public class WatchStreams {

    private static final Logger LOG = LoggerFactory.getLogger(WatchStreams.class);

    /** The other end of a stream. Fails if nobody is there any more. */
    public interface Listener {

        void event(WatchEvent event) throws IOException;

        /** Nothing happened up to this state that was not sent. */
        void position(State at) throws IOException;

        /** Waits until the other side can take an event, if there is a way to know. */
        default void awaitReady() throws IOException {}

        /** Whether the other side has left, if there is a way to know without sending something. */
        default boolean isGone() {
            return false;
        }

        /**
         * Ends the stream.
         *
         * @param failure why it ends, or null if the service stops or nobody listens any more
         * @param release to be called when the stream no longer needs anything
         */
        void end(@Nullable RuntimeException failure, Runnable release);
    }

    private final History history;
    private final Revisions revisions;
    private final ApiKeys keys;
    private final WatchProperties properties;
    private final Counter sent;
    private final Map<Long, Integer> open = new ConcurrentHashMap<>();
    private final CountDownLatch stopping = new CountDownLatch(1);

    WatchStreams(
            History history, Revisions revisions, ApiKeys keys, WatchProperties properties, MeterRegistry metrics) {
        Gauge.builder(
                        "wayleave.watch.streams",
                        open,
                        streams -> streams.values().stream()
                                .mapToInt(Integer::intValue)
                                .sum())
                .description("Open streams of this instance")
                .register(metrics);
        this.sent = Counter.builder("wayleave.watch.events")
                .description("Writes sent to listeners")
                .register(metrics);
        this.history = history;
        this.revisions = revisions;
        this.keys = keys;
        this.properties = properties;
    }

    /**
     * Sends everything after the state that a token names on a thread of its own, or all from now on without a token.
     */
    public void start(Caller caller, @Nullable String token, Listener listener) {
        State after = token == null ? caller.latest().state() : state(caller, token);
        if (!history.isComplete(caller.tenant(), after.revision())) {
            throw expired();
        }
        if (open.merge(caller.tenant(), 1, Integer::sum) > properties.maxStreams()) {
            close(caller);
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "too_many_streams",
                    "A tenant has at most %d streams at a time.".formatted(properties.maxStreams()));
        }
        Thread.ofVirtual().name("watch-" + caller.tenant()).start(() -> {
            RuntimeException failure = null;
            try {
                follow(caller, after, listener);
            } catch (IOException | IllegalStateException e) {
                LOG.debug("The listener is gone: {}", e.getMessage());
            } catch (ApiException e) {
                failure = e;
            } catch (DataAccessException | CannotCreateTransactionException e) {
                failure = e;
                LOG.warn("A stream ends because the database did not answer: {}", e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                listener.end(failure, () -> close(caller));
            }
        });
    }

    private State state(Caller caller, String token) {
        State named = ConsistencyToken.state(caller.tenant(), token);
        long revision = named.revision();
        if (revision > caller.latest().state().revision()
                && revision > revisions.latest(caller.tenant()).state().revision()) {
            throw ConsistencyToken.invalid("The consistency token names a state that does not exist.");
        }
        return named;
    }

    private void close(Caller caller) {
        open.computeIfPresent(caller.tenant(), (tenant, count) -> count == 1 ? null : count - 1);
    }

    private void follow(Caller caller, State after, Listener listener) throws IOException, InterruptedException {
        long last = after.revision();
        // The whole state: a token that forgets what had expired could bring it back in a check.
        State position = after;
        listener.position(position);
        long shown = System.nanoTime();
        do {
            Optional<State> state = keys.stateFor(caller);
            if (state.isEmpty()) {
                throw revoked();
            }
            long latest = state.get().revision();
            long asked = System.nanoTime();
            if (last < latest) {
                List<WatchEvent> events = history.after(caller.tenant(), last, latest);
                // Asked after reading: a client that was too slow for the clean-up must not miss anything unnoticed.
                if (events.isEmpty() || !history.isComplete(caller.tenant(), last)) {
                    throw expired();
                }
                for (WatchEvent event : events) {
                    listener.awaitReady();
                    // A slow listener must not get anything long after its key was revoked.
                    if (System.nanoTime() - asked > properties.pollInterval().toNanos()) {
                        if (keys.stateFor(caller).isEmpty()) {
                            throw revoked();
                        }
                        asked = System.nanoTime();
                    }
                    if (stopping.getCount() == 0) {
                        return;
                    }
                    listener.event(event);
                    sent.increment();
                    last = event.revision();
                    position = State.written(last);
                }
                shown = System.nanoTime();
                if (last < latest) {
                    continue;
                }
            }
            if (System.nanoTime() - shown > properties.positionInterval().toNanos()) {
                listener.position(position);
                shown = System.nanoTime();
            }
            if (stopping.await(properties.pollInterval().toMillis(), TimeUnit.MILLISECONDS)) {
                return;
            }
        } while (!listener.isGone());
    }

    private static ApiException expired() {
        return new ApiException(
                HttpStatus.GONE,
                "position_expired",
                "Changes after this position have been cleaned up. Read the relationships again and watch from there.");
    }

    private static ApiException revoked() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "unauthenticated", "The API key is not valid any more.");
    }

    /** Before the servers, which wait for open calls when they stop. */
    @EventListener(ContextClosedEvent.class)
    void stop() {
        stopping.countDown();
    }
}
