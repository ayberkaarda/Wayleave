package dev.wayleave.schemas;

import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.ConsistencyToken;
import dev.wayleave.tenants.State;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/schema")
class SchemaController {

    record WriteSchema(@NotNull String source) {}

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
        return SchemaView.of(caller, schemas.replace(caller, request.source()));
    }
}
