package dev.wayleave;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import dev.wayleave.Api.Client;
import dev.wayleave.Api.Response;
import dev.wayleave.relationships.Expiry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

@IntegrationTest
class ExpiryTest {

    @Autowired
    Api api;

    @Autowired
    Expiry expiry;

    private static Response write(Client client, String operation, String relationship, Instant expiresAt) {
        return client.write(Map.of(
                "changes",
                List.of(Map.of(
                        "operation", operation, "relationship", relationship, "expiresAt", expiresAt.toString()))));
    }

    /** The answer is in memory and nothing is written, but time passes. */
    @Test
    void accessEndsAtTheMomentAndNotWhenTheRowIsDeleted() {
        Client client = api.documents();
        Instant end = Instant.now().plusMillis(1_500);
        write(client, "TOUCH", "document:a#viewer@user:anna", end).expect(200);
        long before = Long.MAX_VALUE;
        long revision = 0;
        while (Instant.now().isBefore(end.minusMillis(300))) {
            Response response =
                    client.check("document:a", "viewer", "user:anna").expect(200);
            assertThat(response.body().required("allowed").asBoolean()).isTrue();
            revision = response.body().required("revision").asLong();
            before = Math.min(before, revision);
        }
        assertThat(revision).isEqualTo(before).isPositive();
        await().until(() -> Instant.now().isAfter(end.plusMillis(50)));
        assertThat(client.allowed("document:a", "viewer", "user:anna")).isFalse();
        assertThat(client.get("/v1/relationships").body().path("items").isEmpty())
                .isTrue();

        expiry.run();
        assertThat(client.allowed("document:a", "viewer", "user:anna")).isFalse();
    }

    @Test
    void anExpiredRelationshipIsLikeADeletedOne() {
        Client client = api.documents();
        String viewer = "document:a#viewer@user:anna";
        Instant end = Instant.now().plusMillis(400);
        write(client, "CREATE", viewer, end).expect(200);
        assertThat(client.write(Map.of("changes", Api.changes("CREATE", viewer)))
                        .problem(409))
                .isEqualTo("relationship_exists");
        await().until(() -> Instant.now().isAfter(end.plusMillis(50)));
        assertThat(client.write(Map.of(
                                "preconditions",
                                List.of(Map.of("exists", true, "relationship", viewer)),
                                "changes",
                                Api.changes("TOUCH", "document:b#viewer@user:anna")))
                        .problem(409))
                .isEqualTo("precondition_failed");
        client.write(Map.of("changes", Api.changes("CREATE", viewer))).expect(200);
        assertThat(client.allowed("document:a", "viewer", "user:anna")).isTrue();
    }

    @Test
    void touchingChangesTheEnd() {
        Client client = api.documents();
        String viewer = "document:a#viewer@user:anna";
        Instant soon = Instant.now().plusSeconds(1);
        write(client, "TOUCH", viewer, soon).expect(200);
        client.touch(viewer);
        await().until(() -> Instant.now().isAfter(soon.plusMillis(50)));
        assertThat(client.allowed("document:a", "viewer", "user:anna")).isTrue();
        Instant later = Instant.parse("2090-01-01T00:00:00.123456Z");
        write(client, "TOUCH", viewer, later).expect(200);
        assertThat(client.get("/v1/relationships")
                        .body()
                        .at("/items/0/expiresAt")
                        .asString())
                .isEqualTo("2090-01-01T00:00:00.123456Z");
    }

    @Test
    void refusesAnEndThatMakesNoSense() {
        Client client = api.documents();
        String viewer = "document:a#viewer@user:anna";
        assertThat(write(client, "TOUCH", viewer, Instant.now().minusSeconds(1)).problem(422))
                .isEqualTo("expires_in_the_past");
        write(client, "DELETE", viewer, Instant.now().plusSeconds(60)).expect(400);
        write(client, "TOUCH", viewer, Instant.parse("9999-12-31T00:00:00Z")).expect(400);
        write(client, "TOUCH", viewer, Instant.MAX).expect(400);
    }

    @Test
    void theEndBecomesOneWriteAndASchemaMayForgetIt() {
        Client client = api.documents();
        Instant end = Instant.now().plusMillis(400);
        write(client, "TOUCH", "document:a#viewer@user:anna", end).expect(200);
        long before = write(client, "TOUCH", "document:a#owner@user:anna", end)
                .expect(200)
                .body()
                .path("revision")
                .asLong();
        await().until(() -> Instant.now().isAfter(end.plusMillis(50)));
        // One or the other deletes both, and running again changes nothing.
        expiry.run();
        expiry.run();
        await().atMost(Duration.ofSeconds(5))
                .until(() -> client.check("document:a", "viewer", "user:anna")
                                .body()
                                .path("revision")
                                .asLong()
                        == before + 1);
        client.schema("type user {}").expect(200);
    }
}
