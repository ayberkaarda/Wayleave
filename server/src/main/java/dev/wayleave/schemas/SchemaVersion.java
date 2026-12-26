package dev.wayleave.schemas;

import java.time.Instant;

/** A schema as it was written, in force from {@code revision} until the next version. */
public record SchemaVersion(int version, String source, long revision, Instant createdAt, String createdBy) {}
