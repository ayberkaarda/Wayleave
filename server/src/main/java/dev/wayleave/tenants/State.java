package dev.wayleave.tenants;

import java.time.Instant;

/**
 * One fixed state of a tenant: what exists at a revision, without what had expired until a moment. Nothing that is
 * written later and no time that passes changes what is in it.
 *
 * @param expired the last moment at which something expired, or {@link Instant#EPOCH}. All moments until the next one
 *     share a state.
 */
public record State(long revision, Instant expired) {}
