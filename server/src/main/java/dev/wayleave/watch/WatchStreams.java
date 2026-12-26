package dev.wayleave.watch;

import dev.wayleave.tenants.ApiKeys;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.State;
import dev.wayleave.web.ApiException;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;

/**
 * Follows the writes of tenants for as long as somebody listens. A stream may end at any time, for example when the
 * database is away. The client goes on from the last position that it has seen.
 */
@Component
class WatchStreams implements SmartLifecycle {

    private static final Logger LOG = LoggerFactory.getLogger(WatchStreams.class);

    /** The other end of a stream. Fails if nobody is there any more. */
    interface Listener {

        void event(WatchEvent event) throws IOException;

        /** Nothing happened up to this revision that was not sent. */
        void position(long revision) throws IOException;

        void end();
    }

    private final History history;
    private final ApiKeys keys;
    private final WatchProperties properties;
    private final Map<Long, Integer> open = new ConcurrentHashMap<>();
    private volatile CountDownLatch stopping = new CountDownLatch(1);
    private volatile boolean running;

    WatchStreams(History history, ApiKeys keys, WatchProperties properties) {
        this.history = history;
        this.keys = keys;
        this.properties = properties;
    }

    /** Sends everything after the revision on a thread of its own. */
    void start(Caller caller, long after, Listener listener) {
        if (!history.isComplete(caller.tenant(), after)) {
            throw new ApiException(
                    HttpStatus.GONE,
                    "position_expired",
                    "Changes after this position have been cleaned up. Read the relationships again and watch from there.");
        }
        if (open.merge(caller.tenant(), 1, Integer::sum) > properties.maxStreams()) {
            close(caller);
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "too_many_streams",
                    "A tenant has at most %d streams at a time.".formatted(properties.maxStreams()));
        }
        Thread.ofVirtual().name("watch-" + caller.tenant()).start(() -> {
            try {
                follow(caller, after, listener);
            } catch (IOException | IllegalStateException e) {
                LOG.debug("The listener is gone: {}", e.getMessage());
            } catch (DataAccessException | CannotCreateTransactionException e) {
                LOG.warn("A stream ends because the database did not answer: {}", e.getMessage());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                close(caller);
                listener.end();
            }
        });
    }

    private void close(Caller caller) {
        open.computeIfPresent(caller.tenant(), (tenant, count) -> count == 1 ? null : count - 1);
    }

    private void follow(Caller caller, long after, Listener listener) throws IOException, InterruptedException {
        CountDownLatch stop = stopping;
        long last = after;
        listener.position(last);
        long shown = System.nanoTime();
        do {
            Optional<State> state = keys.stateFor(caller);
            if (state.isEmpty()) {
                return;
            }
            long latest = state.get().revision();
            long asked = System.nanoTime();
            if (last < latest) {
                List<WatchEvent> events = history.after(caller.tenant(), last, latest);
                // Asked after reading: a client that was too slow for the clean-up must not miss anything unnoticed.
                if (events.isEmpty() || !history.isComplete(caller.tenant(), last)) {
                    return;
                }
                for (WatchEvent event : events) {
                    // A slow listener must not get anything long after its key was revoked.
                    if (System.nanoTime() - asked > properties.pollInterval().toNanos()) {
                        if (keys.stateFor(caller).isEmpty()) {
                            return;
                        }
                        asked = System.nanoTime();
                    }
                    if (stop.getCount() == 0) {
                        return;
                    }
                    listener.event(event);
                    last = event.revision();
                }
                shown = System.nanoTime();
                if (last < latest) {
                    continue;
                }
            }
            if (System.nanoTime() - shown > properties.positionInterval().toNanos()) {
                listener.position(last);
                shown = System.nanoTime();
            }
            if (stop.await(properties.pollInterval().toMillis(), TimeUnit.MILLISECONDS)) {
                return;
            }
        } while (stop.getCount() > 0);
    }

    @Override
    public void start() {
        stopping = new CountDownLatch(1);
        running = true;
    }

    @Override
    public void stop() {
        stopping.countDown();
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** Before the web server, which waits for open requests when it stops. */
    @Override
    public int getPhase() {
        return Integer.MAX_VALUE;
    }
}
