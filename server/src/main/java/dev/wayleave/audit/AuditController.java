package dev.wayleave.audit;

import dev.wayleave.audit.AuditLog.Action;
import dev.wayleave.audit.AuditLog.Entry;
import dev.wayleave.audit.AuditLog.Filter;
import dev.wayleave.tenants.Caller;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AuditController {

    /** {@code nextCursor} is null on the last page. */
    record AuditPage(List<Entry> items, @Nullable UUID nextCursor) {}

    private final AuditLog log;

    AuditController(AuditLog log) {
        this.log = log;
    }

    /**
     * Who changed what, newest first.
     *
     * @param resource an object, {@code document:roadmap}
     * @param subject exactly as in the relationship, {@code user:anna} or {@code group:design#member}
     * @param actor the ID of a key
     */
    @GetMapping("/v1/audit")
    AuditPage entries(
            @AuthenticationPrincipal Caller caller,
            @RequestParam @Nullable @Pattern(regexp = "[^\\x00-\\x1f\\x7f]*") String resource,
            @RequestParam @Nullable @Pattern(regexp = "[^\\x00-\\x1f\\x7f]*") String subject,
            @RequestParam @Nullable @Pattern(regexp = "[^\\x00-\\x1f\\x7f]*") String actor,
            @RequestParam @Nullable Action action,
            @RequestParam @Nullable UUID cursor,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        List<Entry> found =
                log.before(caller.tenant(), new Filter(resource, subject, actor, action), cursor, limit + 1);
        List<Entry> page = found.subList(0, Math.min(limit, found.size()));
        return new AuditPage(page, found.size() > limit ? page.getLast().id() : null);
    }
}
