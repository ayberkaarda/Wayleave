package dev.wayleave.relationships;

/** Which relationships to list. An empty value matches everything. */
record Filter(String objectType, String objectId, String relation, String subjectType, String subjectId) {}
