package dev.wayleave.grpc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import dev.wayleave.api.v1.WatchResponse;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.Role;
import dev.wayleave.tenants.State;
import io.grpc.stub.ServerCallStreamObserver;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** What is not read must wait in the database and not in the memory of the server. */
@Timeout(20)
class WatchListenerTest {

    private final Connection connection = new Connection();
    private final WatchListener listener =
            new WatchListener(new Caller(1, "key", Role.READER, new Caller.Latest(State.written(1), 0)), connection);

    @Test
    void nothingIsSentUntilTheOtherSideReads() {
        CompletableFuture<Void> sent = send();
        assertThat(connection.messages).isEmpty();
        connection.ready = true;
        connection.onReady.run();
        sent.join();
        assertThat(connection.messages).hasSize(1);
    }

    @Test
    void aCancelledCallEndsTheWait() {
        CompletableFuture<Void> sent = send();
        connection.cancelled = true;
        connection.onCancel.run();
        assertThatThrownBy(sent::join).hasRootCauseInstanceOf(IOException.class);
        listener.end();
        assertThat(connection.messages).isEmpty();
        assertThat(connection.completed).isFalse();
    }

    private CompletableFuture<Void> send() {
        CompletableFuture<Void> sent = new CompletableFuture<>();
        Thread thread = Thread.ofPlatform().daemon().start(() -> {
            try {
                listener.position(1);
                sent.complete(null);
            } catch (IOException e) {
                sent.completeExceptionally(e);
            }
        });
        await().until(() -> thread.getState() == Thread.State.TIMED_WAITING);
        return sent;
    }

    private static final class Connection extends ServerCallStreamObserver<WatchResponse> {

        private final List<WatchResponse> messages = new CopyOnWriteArrayList<>();
        private volatile boolean ready;
        private volatile boolean cancelled;
        private volatile boolean completed;
        private Runnable onReady = () -> {};
        private Runnable onCancel = () -> {};

        @Override
        public boolean isReady() {
            return ready;
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        @Override
        public void setOnReadyHandler(Runnable handler) {
            onReady = handler;
        }

        @Override
        public void setOnCancelHandler(Runnable handler) {
            onCancel = handler;
        }

        @Override
        public void onNext(WatchResponse message) {
            messages.add(message);
        }

        @Override
        public void onCompleted() {
            completed = true;
        }

        @Override
        public void onError(Throwable failure) {}

        @Override
        public void setCompression(String compression) {}

        @Override
        public void disableAutoInboundFlowControl() {}

        @Override
        public void request(int count) {}

        @Override
        public void setMessageCompression(boolean enable) {}
    }
}
