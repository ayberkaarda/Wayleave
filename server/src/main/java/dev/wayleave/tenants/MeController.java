package dev.wayleave.tenants;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** What a key is good for. The console asks this before it shows anything. */
@RestController
class MeController {

    /** The key that sent the request, and its tenant. */
    record Me(String tenant, String keyId, String keyName, Role role) {}

    private final ApiKeys keys;

    MeController(ApiKeys keys) {
        this.keys = keys;
    }

    @GetMapping("/v1/me")
    Me me(@AuthenticationPrincipal Caller caller) {
        return keys.describe(caller);
    }
}
