package dev.wayleave.checks;

import dev.wayleave.checks.Checks.CheckRequest;
import dev.wayleave.checks.Checks.CheckResponse;
import dev.wayleave.checks.Checks.ExpandRequest;
import dev.wayleave.checks.Checks.ExpandResponse;
import dev.wayleave.checks.Lists.ObjectPage;
import dev.wayleave.checks.Lists.ResourcesRequest;
import dev.wayleave.checks.Lists.SubjectsRequest;
import dev.wayleave.tenants.Caller;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CheckController {

    private final Checks checks;
    private final Lists lists;

    CheckController(Checks checks, Lists lists) {
        this.checks = checks;
        this.lists = lists;
    }

    /** Whether the subject has the permission on the resource, and why. */
    @PostMapping("/v1/check")
    CheckResponse check(@AuthenticationPrincipal Caller caller, @Valid @RequestBody CheckRequest request) {
        return checks.check(caller, request);
    }

    /** Everybody who has the permission on the resource, and through what. */
    @PostMapping("/v1/expand")
    ExpandResponse expand(@AuthenticationPrincipal Caller caller, @Valid @RequestBody ExpandRequest request) {
        return checks.expand(caller, request);
    }

    /** The objects of a type that the subject has the permission on. */
    @PostMapping("/v1/list-resources")
    ObjectPage resources(@AuthenticationPrincipal Caller caller, @Valid @RequestBody ResourcesRequest request) {
        return lists.resources(caller, request);
    }

    /** The objects of a type, for example users, that have the permission on the resource. */
    @PostMapping("/v1/list-subjects")
    ObjectPage subjects(@AuthenticationPrincipal Caller caller, @Valid @RequestBody SubjectsRequest request) {
        return lists.subjects(caller, request);
    }
}
