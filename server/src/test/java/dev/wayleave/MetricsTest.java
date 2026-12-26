package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;

import dev.wayleave.Api.Client;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The numbers that the dashboard shows. */
@IntegrationTest
class MetricsTest {

    @Autowired
    Api api;

    @Autowired
    MeterRegistry metrics;

    private double count(String name, String... tags) {
        return metrics.get(name).tags(tags).counter().count();
    }

    /** There is one timer for each kind of failure, and one for none. */
    private long evaluations() {
        return metrics.find("wayleave.evaluation").timers().stream()
                .mapToLong(Timer::count)
                .sum();
    }

    @Test
    void countsWhereAnswersComeFrom() {
        Client client = api.documents();
        client.touch("document:a#viewer@user:anna");
        double evaluated = count("wayleave.checks", "source", "evaluated");
        double memory = count("wayleave.checks", "source", "memory");
        long timed = evaluations();
        for (int i = 0; i < 3; i++) {
            client.allowed("document:a", "viewer", "user:anna");
        }
        assertThat(count("wayleave.checks", "source", "evaluated") - evaluated).isEqualTo(1);
        assertThat(count("wayleave.checks", "source", "memory") - memory).isEqualTo(2);
        assertThat(evaluations() - timed).isEqualTo(1);
    }

    /** Other tests fail on purpose too, so only what is added counts. */
    private double failures(String code) {
        Counter counter = metrics.find("wayleave.failures").tag("code", code).counter();
        return counter == null ? 0 : counter.count();
    }

    @Test
    void countsWhatFiltersAndSpringRefuse() {
        assertThat(metrics.find("wayleave.failures").tag("code", "unavailable").counter())
                .as("known before the first failure")
                .isNotNull();
        Client client = api.tenant();
        double unauthenticated = failures("unauthenticated");
        double invalid = failures("invalid_request");
        double bad = failures("bad_request");
        client.with("wl_wrong").get("/v1/schema").expect(401);
        client.get("/v1/audit?limit=0").expect(400);
        client.get("/v1/audit?action=NOTHING").expect(400);
        assertThat(failures("unauthenticated") - unauthenticated).isEqualTo(1);
        assertThat(failures("invalid_request") - invalid).isEqualTo(1);
        assertThat(failures("bad_request") - bad).isEqualTo(1);
    }

    @Test
    void countsChangesAndRefusals() {
        Client client = api.documents();
        double created = count("wayleave.changes", "operation", "CREATE");
        client.write(Map.of("changes", Api.changes("CREATE", "document:a#viewer@user:anna")))
                .expect(200);
        client.write(Map.of("changes", Api.changes("CREATE", "document:a#viewer@user:anna")))
                .expect(409);
        assertThat(count("wayleave.changes", "operation", "CREATE") - created).isEqualTo(1);
        assertThat(count("wayleave.failures", "code", "relationship_exists")).isPositive();
    }
}
