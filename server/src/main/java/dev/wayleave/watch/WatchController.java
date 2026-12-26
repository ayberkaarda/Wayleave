package dev.wayleave.watch;

import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.ConsistencyToken;
import dev.wayleave.tenants.Revisions;
import dev.wayleave.tenants.State;
import java.io.IOException;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
class WatchController {

    /** The state up to which everything was sent. */
    record Position(long revision, String token) {}

    private final WatchStreams streams;
    private final Revisions revisions;

    WatchController(WatchStreams streams, Revisions revisions) {
        this.streams = streams;
        this.revisions = revisions;
    }

    /**
     * All writes after a token as server-sent events, or all from now on without one. The ID of every event is a token to
     * go on from. A browser sends the last one by itself when it connects again.
     */
    @GetMapping(path = "/v1/watch", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter watch(
            @AuthenticationPrincipal Caller caller,
            @RequestParam @Nullable String after,
            @RequestHeader(name = "Last-Event-ID") @Nullable String lastEventId) {
        String token = lastEventId == null || lastEventId.isEmpty() ? after : lastEventId;
        long revision = token == null ? caller.latest().state().revision() : revision(caller, token);
        SseEmitter emitter = new SseEmitter(0L);
        streams.start(caller, revision, new WatchStreams.Listener() {
            @Override
            public void event(WatchEvent event) throws IOException {
                emitter.send(
                        SseEmitter.event().name("write").id(event.token()).data(event, MediaType.APPLICATION_JSON));
            }

            @Override
            public void position(long at) throws IOException {
                String here = ConsistencyToken.of(caller.tenant(), State.written(at));
                emitter.send(SseEmitter.event()
                        .name("position")
                        .id(here)
                        .data(new Position(at, here), MediaType.APPLICATION_JSON));
            }

            @Override
            public void end() {
                try {
                    emitter.complete();
                } catch (IllegalStateException e) {
                    // The listener left, and the web server has already ended the request.
                }
            }
        });
        return emitter;
    }

    private long revision(Caller caller, String token) {
        long revision = ConsistencyToken.state(caller.tenant(), token).revision();
        if (revision > caller.latest().state().revision()
                && revision > revisions.latest(caller.tenant()).state().revision()) {
            throw ConsistencyToken.invalid("The consistency token names a state that does not exist.");
        }
        return revision;
    }
}
