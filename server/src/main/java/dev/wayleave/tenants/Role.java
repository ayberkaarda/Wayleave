package dev.wayleave.tenants;

/** What a key may do. Each role includes the ones before it. */
public enum Role {
    /** Checks and reads. */
    READER,
    /** Also changes relationships. */
    WRITER,
    /** Also changes the schema and the keys. */
    ADMIN
}
