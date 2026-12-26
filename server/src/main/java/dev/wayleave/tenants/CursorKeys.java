package dev.wayleave.tenants;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Signs what a client carries from one page to the next. Every tenant has a key of its own, which never changes. */
@Component
public class CursorKeys {

    private static final String ALGORITHM = "HmacSHA256";

    private final Cache<Long, byte[]> keys =
            Caffeine.newBuilder().maximumSize(10_000).build();
    private final JdbcClient jdbc;

    CursorKeys(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public byte[] sign(long tenant, String text) {
        byte[] key = keys.get(
                tenant,
                id -> jdbc.sql("select cursor_key from tenant where id = :id")
                        .param("id", id)
                        .query(byte[].class)
                        .single());
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
