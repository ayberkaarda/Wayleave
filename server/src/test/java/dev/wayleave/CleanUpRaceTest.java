package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;

import dev.wayleave.Api.Client;
import dev.wayleave.relationships.HistoryCleanUp;
import dev.wayleave.relationships.RelationshipStore;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@IntegrationTest
class CleanUpRaceTest {

    private static final Map<String, String> FAST = Map.of("mode", "MINIMIZE_LATENCY");

    @Autowired
    Api api;

    @Autowired
    HistoryCleanUp cleanUp;

    @MockitoSpyBean
    RelationshipStore store;

    /** Everything was fine when the check began. A look at the horizon before reading would not notice. */
    @Test
    void aStateThatIsCleanedUpDuringACheckIsAnError() {
        Client client = api.tenant();
        client.schema("""
                type user {}
                type document { relation viewer: user relation banned: user permission view = viewer - banned }
                """).expect(200);
        client.touch("document:a#viewer@user:anna", "document:a#banned@user:anna");
        // Another question makes the fast checks share this state.
        client.check("document:b", "view", "user:anna", FAST).expect(200);
        client.delete("document:a#banned@user:anna");
        doAnswer(reading -> {
                    assertThat(cleanUp.run(Duration.ZERO)).isPositive();
                    return reading.callRealMethod();
                })
                .when(store)
                .around(anyLong(), any(), any(), any(), any(), any());
        assertThat(client.check("document:a", "view", "user:anna", FAST).problem(503))
                .isEqualTo("state_expired");
    }
}
