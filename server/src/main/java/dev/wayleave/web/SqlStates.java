package dev.wayleave.web;

import java.sql.SQLException;

/** The PostgreSQL error codes that the service reacts to. */
public final class SqlStates {

    public static final String SERIALIZATION_FAILURE = "40001";
    public static final String DEADLOCK = "40P01";
    public static final String LOCK_TIMEOUT = "55P03";

    private SqlStates() {}

    /** Whether the connection broke, the server is stopping or out of resources, or a statement took too long. */
    public static boolean isOutage(Throwable error) {
        String state = of(error);
        return state != null && (state.startsWith("08") || state.startsWith("57") || state.startsWith("53"));
    }

    /** The SQL state behind an exception, or null if the database did not cause it. */
    public static String of(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                return sql.getSQLState();
            }
        }
        return null;
    }
}
