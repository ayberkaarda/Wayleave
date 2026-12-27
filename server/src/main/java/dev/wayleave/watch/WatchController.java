package dev.wayleave.watch;

import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.ConsistencyToken;
import dev.wayleave.tenants.State;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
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

    WatchController(WatchStreams streams) {
        this.streams = streams;
    }

    /**
     * All writes after a token as server-sent events, or all from now on without one. The ID of every event is a token to
     * go on from. A browser sends the last one by itself when it connects again.
     */
    @ApiResponse(
            responseCode = "200",
            description =
                    "Events. `position` has {revision, token}: everything up to there was sent. `write` has {revision, "
                            + "token, at, schemaVersion, changes: [{operation, relationship, expiresAt}]}. The ID of each is a "
                            + "token to go on from.",
            content = @Content(mediaType = MediaType.TEXT_EVENT_STREAM_VALUE, schema = @Schema(type = "string")))
    @GetMapping(path = "/v1/watch", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter watch(
            @AuthenticationPrincipal Caller caller,
            @RequestParam @Nullable String after,
            @RequestHeader(name = "Last-Event-ID") @Nullable String lastEventId) {
        String token = lastEventId == null || lastEventId.isEmpty() ? after : lastEventId;
        SseEmitter emitter = new SseEmitter(0L);
        streams.start(caller, token, new WatchStreams.Listener() {
            @Override
            public void event(WatchEvent event) throws IOException {
                emitter.send(
                        SseEmitter.event().name("write").id(event.token()).data(event, MediaType.APPLICATION_JSON));
            }

            @Override
            public void position(State at) throws IOException {
                String here = ConsistencyToken.of(caller.tenant(), at);
                emitter.send(SseEmitter.event()
                        .name("position")
                        .id(here)
                        .data(new Position(at.revision(), here), MediaType.APPLICATION_JSON));
            }

            @Override
            public void end(@Nullable RuntimeException failure, Runnable release) {
                // A listener that connects again gets the reason as an ordinary answer.
                try {
                    emitter.complete();
                } catch (IllegalStateException e) {
                    // The listener left, and the web server has already ended the request.
                }
                release.run();
            }
        });
        return emitter;
    }
}
