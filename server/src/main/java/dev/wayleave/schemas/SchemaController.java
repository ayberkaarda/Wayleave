package dev.wayleave.schemas;

import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.ConsistencyToken;
import dev.wayleave.tenants.State;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/schema")
class SchemaController {

    /** With {@code expectedVersion}, nothing happens if another version is in force. 0 means that there is none yet. */
    record WriteSchema(
            @NotNull String source, @Nullable @Min(0) Integer expectedVersion) {}

    /** {@code createdBy} is the ID of the key. */
    record VersionView(int version, String source, long revision, Instant createdAt, String createdBy) {}

    /** Newest first. {@code nextCursor} is null on the last page. */
    record Versions(List<VersionView> items, @Nullable Integer nextCursor) {}

    /** {@code token} names the first state with this version. */
    record SchemaView(int version, String source, long revision, Instant createdAt, String token) {

        static SchemaView of(Caller caller, SchemaVersion version) {
            return new SchemaView(
                    version.version(),
                    version.source(),
                    version.revision(),
                    version.createdAt(),
                    ConsistencyToken.of(caller.tenant(), State.written(version.revision())));
        }
    }

    private final SchemaService schemas;

    SchemaController(SchemaService schemas) {
        this.schemas = schemas;
    }

    @GetMapping
    SchemaView current(@AuthenticationPrincipal Caller caller) {
        return SchemaView.of(caller, schemas.current(caller));
    }

    @PutMapping
    SchemaView replace(@AuthenticationPrincipal Caller caller, @Valid @RequestBody WriteSchema request) {
        return SchemaView.of(caller, schemas.replace(caller, request.source(), request.expectedVersion()));
    }

    /** The versions that were ever in force, newest first. */
    @GetMapping("/versions")
    Versions versions(
            @AuthenticationPrincipal Caller caller,
            @RequestParam @Nullable @Min(1) Integer cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int limit) {
        List<SchemaVersion> found = schemas.before(caller.tenant(), cursor == null ? Integer.MAX_VALUE : cursor, limit);
        return new Versions(
                found.stream()
                        .map(one -> new VersionView(
                                one.version(), one.source(), one.revision(), one.createdAt(), one.createdBy()))
                        .toList(),
                found.isEmpty() || found.getLast().version() == 1
                        ? null
                        : found.getLast().version());
    }
}
