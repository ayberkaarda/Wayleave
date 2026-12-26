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

/** Sends only as fast as the other side reads. Otherwise all that it does not read would pile up in memory. */
final class WatchListener implements WatchStreams.Listener {

    private static final long PATIENCE = TimeUnit.SECONDS.toNanos(60);

    private final Caller caller;
    private final ServerCallStreamObserver<WatchResponse> observer;

    /** Must be called before the method of the service returns. */
    WatchListener(Caller caller, ServerCallStreamObserver<WatchResponse> observer) {
        this.caller = caller;
        this.observer = observer;
        observer.setOnReadyHandler(this::changed);
        observer.setOnCancelHandler(this::changed);
    }

    private synchronized void changed() {
        notifyAll();
    }

    @Override
    public void event(WatchEvent event) throws IOException {
        send(Translation.event(event));
    }

    @Override
    public void position(long revision) throws IOException {
        send(WatchResponse.newBuilder()
                .setToken(ConsistencyToken.of(caller.tenant(), State.written(revision)))
                .build());
    }

    private synchronized void send(WatchResponse message) throws IOException {
        long begin = System.nanoTime();
        while (!observer.isReady()) {
            long left = PATIENCE - (System.nanoTime() - begin);
            if (observer.isCancelled() || left <= 0) {
                throw new IOException("Nobody reads the stream");
            }
            try {
                TimeUnit.NANOSECONDS.timedWait(this, left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException(e);
            }
        }
        observer.onNext(message);
    }

    @Override
    public synchronized void end() {
        if (!observer.isCancelled()) {
            observer.onCompleted();
        }
    }
}
