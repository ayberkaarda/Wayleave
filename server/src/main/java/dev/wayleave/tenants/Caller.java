package dev.wayleave.tenants;

/**
 * Who sent the request. The tenant comes from here and from nowhere else.
 *
 * @param latest the state of the tenant when the key was looked up
 */
public record Caller(long tenant, String keyId, Role role, Latest latest) {

    /**
     * The last committed revision at a moment after the request had arrived. Every write that was finished before the
     * request was sent is in it.
     *
     * @param readAt {@link System#nanoTime} just before it was read
     */
    public record Latest(long revision, long readAt) {}
}
