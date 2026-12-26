package dev.wayleave.schemas;

import dev.wayleave.tenants.Caller;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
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

    private final SchemaService schemas;

    SchemaController(SchemaService schemas) {
        this.schemas = schemas;
    }

    @GetMapping
    SchemaVersion current(@AuthenticationPrincipal Caller caller) {
        return schemas.current(caller.tenant());
    }

    @PutMapping
    SchemaVersion replace(@AuthenticationPrincipal Caller caller, @Valid @RequestBody WriteSchema request) {
        return schemas.replace(caller, request.source());
    }
}
