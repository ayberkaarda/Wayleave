package dev.wayleave.checks;

import dev.wayleave.tenants.ConsistencyToken;
import dev.wayleave.tenants.State;
import dev.wayleave.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

/** Where the next page begins. It names the state of the first page, so all pages together are one consistent list. */
record ListCursor(State state, String after) {

    private static final Pattern FORMAT = Pattern.compile("(wt_[\\w-]+)\\.([0-9]{1,17})\\.([\\w-]*)");

    String text(long tenant) {
        return ConsistencyToken.of(tenant, state.revision())
                + "." + ChronoUnit.MICROS.between(Instant.EPOCH, state.expired())
                + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(after.getBytes(StandardCharsets.UTF_8));
    }

    static ListCursor parse(long tenant, String text) {
        Matcher parts = FORMAT.matcher(text);
        if (!parts.matches()) {
            throw invalid();
        }
        try {
            return new ListCursor(
                    new State(
                            ConsistencyToken.revision(tenant, parts.group(1)),
                            Instant.EPOCH.plus(Long.parseLong(parts.group(2)), ChronoUnit.MICROS)),
                    new String(Base64.getUrlDecoder().decode(parts.group(3)), StandardCharsets.UTF_8));
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
    }

    static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "invalid_cursor", "This is not a cursor of the tenant.");
    }
}
