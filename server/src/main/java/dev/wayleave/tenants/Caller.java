package dev.wayleave.tenants;

/** Who sent the request. The tenant comes from here and from nowhere else. */
public record Caller(long tenant, String keyId, Role role) {}
