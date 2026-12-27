package dev.wayleave.relationships;

import dev.wayleave.domain.Relationship;
import dev.wayleave.tenants.Caller;
import dev.wayleave.tenants.ConsistencyToken;
import dev.wayleave.tenants.State;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.time.Instant;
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

    /** {@code token} names the state after the write. A check that carries it sees at least this state. */
    record Written(long revision, String token) {}

    /** {@code expiresAt} is null if the relationship does not end by itself. */
    record Item(Relationship relationship, @Nullable Instant expiresAt) {}

    /** {@code nextCursor} is null on the last page. */
    record RelationshipPage(List<Item> items, @Nullable String nextCursor) {}

    private final WriteService writes;
    private final RelationshipStore store;

    RelationshipController(WriteService writes, RelationshipStore store) {
        this.writes = writes;
        this.store = store;
    }

    @PostMapping("/write")
    Written write(@AuthenticationPrincipal Caller caller, @Valid @RequestBody WriteRequest request) {
        long revision = writes.write(
                caller.tenant(),
                caller.keyId(),
                request.preconditions() == null ? List.of() : request.preconditions(),
                request.changes());
        return new Written(revision, ConsistencyToken.of(caller.tenant(), State.written(revision)));
    }

    /** The relationships that exist now, oldest first. */
    @GetMapping
    RelationshipPage list(
            @AuthenticationPrincipal Caller caller,
            @RequestParam(defaultValue = "") @Pattern(regexp = "[^\\x00-\\x1f\\x7f]*") String objectType,
            @RequestParam(defaultValue = "") @Pattern(regexp = "[^\\x00-\\x1f\\x7f]*") String objectId,
            @RequestParam(defaultValue = "") @Pattern(regexp = "[^\\x00-\\x1f\\x7f]*") String relation,
            @RequestParam(defaultValue = "") @Pattern(regexp = "[^\\x00-\\x1f\\x7f]*") String subjectType,
            @RequestParam(defaultValue = "") @Pattern(regexp = "[^\\x00-\\x1f\\x7f]*") String subjectId,
            @RequestParam(defaultValue = "0-0") @Pattern(regexp = Cursor.FORMAT) String cursor,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        Filter filter = new Filter(objectType, objectId, relation, subjectType, subjectId);
        List<RelationshipStore.Row> rows = store.list(caller.tenant(), filter, Cursor.parse(cursor), limit + 1);
        List<RelationshipStore.Row> page = rows.subList(0, Math.min(limit, rows.size()));
        return new RelationshipPage(
                page.stream()
                        .map(row -> new Item(row.relationship(), row.expiresAt()))
                        .toList(),
                rows.size() > limit ? page.getLast().place().toString() : null);
    }
}
