package dev.wayleave.tenants;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The keys of the tenant that work. */
@RestController
@RequestMapping("/v1/keys")
class KeyController {

    record CreateKey(
            @NotBlank @Size(max = 100) @Pattern(regexp = "[^\\x00-\\x1f\\x7f]*")
            String name,

            @NotNull Role role) {}

    /** The only answer that contains the secret. */
    record CreatedKey(String id, String name, Role role, String secret) {}

    record Keys(List<ApiKeys.KeyView> items) {}

    private final ApiKeys keys;
    private final KeyService service;

    KeyController(ApiKeys keys, KeyService service) {
        this.keys = keys;
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    CreatedKey create(@AuthenticationPrincipal Caller caller, @Valid @RequestBody CreateKey request) {
        NewKey key =
                service.create(caller.tenant(), caller.keyId(), request.name().strip(), request.role());
        return new CreatedKey(key.id(), request.name().strip(), request.role(), key.secret());
    }

    @GetMapping
    Keys list(@AuthenticationPrincipal Caller caller) {
        return new Keys(keys.list(caller.tenant()));
    }

    /** Takes effect with the next request. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@AuthenticationPrincipal Caller caller, @PathVariable String id) {
        service.revoke(caller.tenant(), caller.keyId(), id);
    }
}
