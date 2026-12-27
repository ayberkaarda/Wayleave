package dev.wayleave.relationships;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;

import dev.wayleave.Api;
import dev.wayleave.Api.Client;
import dev.wayleave.IntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@IntegrationTest
class PreconditionTest {

    @Autowired
    Api api;

    @MockitoSpyBean
    RelationshipStore store;

    /** Both end at the same time, so there is no moment at which one exists and the other does not. */
    @Test
    void allPreconditionsAreAboutOneMoment() {
        Client client = api.documents();
        Instant end = Instant.now().plusMillis(1_500);
        List<Map<String, String>> both = List.of("document:a#viewer@user:anna", "document:b#viewer@user:anna").stream()
                .map(one -> Map.of("operation", "TOUCH", "relationship", one, "expiresAt", end.toString()))
                .toList();
        client.write(Map.of("changes", both)).expect(200);
        doAnswer(looking -> {
                    Object found = looking.callRealMethod();
                    await().until(() -> Instant.now().isAfter(end.plusMillis(200)));
                    return found;
                })
                .when(store)
                .exists(anyLong(), any(), any());
        assertThat(client.write(Map.of(
                                "preconditions",
                                List.of(
                                        Map.of("exists", true, "relationship", "document:a#viewer@user:anna"),
                                        Map.of("exists", false, "relationship", "document:b#viewer@user:anna")),
                                "changes",
                                Api.changes("TOUCH", "document:c#viewer@user:anna")))
                        .problem(409))
                .isEqualTo("precondition_failed");
    }
}
