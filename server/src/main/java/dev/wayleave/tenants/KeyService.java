package dev.wayleave.tenants;

import dev.wayleave.tenants.ApiKeys.KeyView;
import dev.wayleave.web.ApiException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class KeyService {

    static final int MAX_KEYS = 100;

    private final ApiKeys keys;

    KeyService(ApiKeys keys) {
        this.keys = keys;
    }

    /** Creates a key, as long as the tenant does not have too many. */
    @Transactional
    public NewKey create(long tenant, String actor, String name, Role role) {
        keys.lock(tenant, actor);
        if (keys.list(tenant).size() >= MAX_KEYS) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "too_many_keys",
                    "A tenant has at most %d keys. Revoke one.".formatted(MAX_KEYS));
        }
        NewKey key = NewKey.random();
        keys.add(tenant, key, name, role);
        return key;
    }

    /** Revokes a key, but never the last one that could create another. */
    @Transactional
    public void revoke(long tenant, String actor, String id) {
        keys.lock(tenant, actor);
        List<KeyView> working = keys.list(tenant);
        KeyView revoked = working.stream()
                .filter(key -> key.id().equals(id))
                .findFirst()
                .orElseThrow(() -> ApiException.notFound("working key", id));
        if (revoked.role() == Role.ADMIN
                && working.stream().filter(key -> key.role() == Role.ADMIN).count() == 1) {
            throw new ApiException(
                    HttpStatus.CONFLICT, "last_admin_key", "This is the last admin key. Create another one first.");
        }
        keys.revoke(tenant, id);
    }
}
