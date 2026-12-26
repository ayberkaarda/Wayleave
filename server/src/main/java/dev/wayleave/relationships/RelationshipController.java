package dev.wayleave.relationships;

import dev.wayleave.domain.Relationship;
import dev.wayleave.tenants.Caller;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/relationships")
class RelationshipController {

    record Written(long revision) {}

    /** {@code nextCursor} is null on the last page. */
    record Page(List<Relationship> items, @Nullable String nextCursor) {}

    private final WriteService writes;
    private final RelationshipStore store;

    RelationshipController(WriteService writes, RelationshipStore store) {
        this.writes = writes;
        this.store = store;
    }

    @PostMapping("/write")
    Written write(@AuthenticationPrincipal Caller caller, @Valid @RequestBody WriteRequest request) {
        return new Written(writes.write(
                caller.tenant(),
                request.preconditions() == null ? List.of() : request.preconditions(),
                request.changes()));
    }

    /** The relationships that exist now, oldest first. */
    @GetMapping
    Page list(
            @AuthenticationPrincipal Caller caller,
            @RequestParam(defaultValue = "") String objectType,
            @RequestParam(defaultValue = "") String objectId,
            @RequestParam(defaultValue = "") String relation,
            @RequestParam(defaultValue = "") String subjectType,
            @RequestParam(defaultValue = "") String subjectId,
            @RequestParam(defaultValue = "0-0") @Pattern(regexp = Cursor.FORMAT) String cursor,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        Filter filter = new Filter(objectType, objectId, relation, subjectType, subjectId);
        List<RelationshipStore.Row> rows = store.list(caller.tenant(), filter, Cursor.parse(cursor), limit + 1);
        List<RelationshipStore.Row> page = rows.subList(0, Math.min(limit, rows.size()));
        return new Page(
                page.stream().map(RelationshipStore.Row::relationship).toList(),
                rows.size() > limit ? page.getLast().place().toString() : null);
    }
}
