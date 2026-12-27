package dev.wayleave.grpc;

import dev.wayleave.api.v1.WatchResponse;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.ConsistencyToken;
import dev.wayleave.tenants.State;
import dev.wayleave.watch.WatchEvent;
import dev.wayleave.watch.WatchStreams;
import io.grpc.stub.ServerCallStreamObserver;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;

/** Sends only as fast as the other side reads. Otherwise all that it does not read would pile up in memory. */
final class WatchListener implements WatchStreams.Listener {

    private static final long PATIENCE = TimeUnit.SECONDS.toNanos(60);

    private final Caller caller;
    private final ServerCallStreamObserver<WatchResponse> observer;
    private boolean closed;
    private @Nullable Runnable whenClosed;

    /** Must be called before the method of the service returns. */
    WatchListener(Caller caller, ServerCallStreamObserver<WatchResponse> observer) {
        this.caller = caller;
        this.observer = observer;
        observer.setOnReadyHandler(this::changed);
        observer.setOnCancelHandler(this::closed);
        observer.setOnCloseHandler(this::closed);
    }

    private synchronized void changed() {
        notifyAll();
    }

    private synchronized void closed() {
        closed = true;
        notifyAll();
        if (whenClosed != null) {
            whenClosed.run();
            whenClosed = null;
        }
    }

    @Override
    public synchronized void awaitReady() throws IOException {
        long begin = System.nanoTime();
        while (!observer.isReady()) {
            long left = PATIENCE - (System.nanoTime() - begin);
            if (closed || observer.isCancelled() || left <= 0) {
                throw new IOException("Nobody reads the stream");
            }
            try {
                TimeUnit.NANOSECONDS.timedWait(this, left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
        }
    }

    @Override
    public void event(WatchEvent event) throws IOException {
        send(Translation.event(event));
    }

    @Override
    public void position(State at) throws IOException {
        send(WatchResponse.newBuilder()
                .setToken(ConsistencyToken.of(caller.tenant(), at))
                .build());
    }

    private synchronized void send(WatchResponse message) throws IOException {
        if (closed) {
            throw new IOException("The call is closed");
        }
        awaitReady();
        observer.onNext(message);
    }

    @Override
    public synchronized boolean isGone() {
        return closed;
    }

    /** If the other side does not read, the end waits behind the last event, and both still need memory. */
    @Override
    public synchronized void end(@Nullable RuntimeException failure, Runnable release) {
        if (closed) {
            release.run();
            return;
        }
        whenClosed = release;
        if (observer.isCancelled()) {
            return;
        }
        if (failure == null) {
            observer.onCompleted();
        } else {
            observer.onError(Statuses.of(failure));
        }
    }
}
