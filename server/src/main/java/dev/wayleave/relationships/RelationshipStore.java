package dev.wayleave.relationships;

import dev.wayleave.domain.ObjectRef;
import dev.wayleave.domain.Place;
import dev.wayleave.domain.Relationship;
import dev.wayleave.domain.Relationships;
import dev.wayleave.domain.Subject;
import dev.wayleave.domain.SubjectSet;
import dev.wayleave.schemas.StoredShapes;
import dev.wayleave.tenants.State;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Repository;

/** Every query names the tenant. */
@Repository
public class RelationshipStore implements StoredShapes {

    /** A relationship with its place in the list. */
    record Row(
            Cursor place,
            Relationship relationship,
            @Nullable Instant expiresAt) {}

    /** What a write did to one relationship. */
    public record Recorded(
            long revision,
            boolean created,
            Relationship relationship,
            @Nullable Instant expiresAt) {}

    private static final String COLUMNS =
            " r.created_revision, r.position, r.object_type, r.object_id, r.relation, r.subject_type, r.subject_id, r.subject_relation, r.expires_at ";

    /**
     * The last condition means "= 9223372036854775807". Written like that, the partial indexes for other questions would
     * fit too, and a new database without statistics takes one that reads every relationship of the same kind.
     */
    private static final String THIS_ONE = """
             where tenant_id = :tenant and object_type = :objectType and object_id = :objectId and relation = :relation
               and subject_type = :subjectType and subject_id = :subjectId and subject_relation = :subjectRelation
               and deleted_revision >= 9223372036854775807
            """;

    private static final String IN_SETS = """
              from unnest(cast(:types as text[]), cast(:ids as text[]), cast(:relations as text[])) as s (type, id, relation)
              join relationship r on r.tenant_id = :tenant and r.object_type = s.type and r.object_id = s.id
                   and r.relation = s.relation
             where r.created_revision <= :revision and r.deleted_revision > :revision and r.expires_at > :expired
            """;

    private final JdbcClient jdbc;

    RelationshipStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** One state. It stays the same whatever is written later. */
    public Relationships at(long tenant, State state) {
        return new Relationships() {
            @Override
            public Optional<Relationship> naming(Collection<SubjectSet> sets, Subject subject) {
                return subject(sets(IN_SETS + """
                                   and r.subject_type = :subjectType and r.subject_id = :subjectId
                                   and r.subject_relation = :subjectRelation
                                 limit 1
                                """, sets), subject)
                        .query((rs, row) -> relationship(rs))
                        .optional();
            }

            @Override
            public List<Relationship> toSets(Collection<SubjectSet> sets, int limit) {
                return subjectSets(sets)
                        .param("limit", limit)
                        .query((rs, row) -> relationship(rs))
                        .list();
            }

            @Override
            public List<Relationship> of(SubjectSet set, int limit) {
                // Without a join, so the order comes from the index and only the first rows are read.
                return jdbc.sql("select" + COLUMNS + """
                                  from relationship r
                                 where r.tenant_id = :tenant and r.object_type = :type and r.object_id = :id
                                   and r.relation = :relation
                                   and r.created_revision <= :revision and r.deleted_revision > :revision
                                   and r.expires_at > :expired
                                 order by r.subject_type, r.subject_id, r.subject_relation limit :limit
                                """)
                        .param("tenant", tenant)
                        .param("revision", state.revision())
                        .param("expired", time(state.expired()))
                        .param("type", set.object().type())
                        .param("id", set.object().id())
                        .param("relation", set.relation())
                        .param("limit", limit)
                        .query((rs, row) -> relationship(rs))
                        .list();
            }

            @Override
            public List<Relationship> of(Collection<Place> relations, Collection<Subject> subjects, int limit) {
                return jdbc.sql("select" + COLUMNS + """
                                  from unnest(cast(:types as text[]), cast(:ids as text[]), cast(:members as text[]))
                                       as s (type, id, relation)
                                 cross join unnest(cast(:objectTypes as text[]), cast(:relations as text[]))
                                       as k (type, relation)
                                  join relationship r on r.tenant_id = :tenant and r.subject_type = s.type
                                       and r.subject_id = s.id and r.subject_relation = s.relation
                                       and r.object_type = k.type and r.relation = k.relation
                                 where r.created_revision <= :revision and r.deleted_revision > :revision
                                   and r.expires_at > :expired
                                 limit :limit
                                """)
                        .param("tenant", tenant)
                        .param("revision", state.revision())
                        .param("expired", time(state.expired()))
                        .param(
                                "types",
                                column(subjects, subject -> subject.object().type()))
                        .param(
                                "ids",
                                column(subjects, subject -> subject.object().id()))
                        .param(
                                "members",
                                column(
                                        subjects,
                                        subject -> subject.set()
                                                .map(SubjectSet::relation)
                                                .orElse("")))
                        .param("objectTypes", column(relations, Place::type))
                        .param("relations", column(relations, Place::member))
                        .param("limit", limit)
                        .query((rs, row) -> relationship(rs))
                        .list();
            }

            @Override
            public List<ObjectRef> singles(Collection<SubjectSet> sets, String type, int limit) {
                // Not sorted and with repetitions, so reading ends at the limit however large the sets are.
                return sets(IN_SETS + """
                                   and r.subject_type = :subjectType and r.subject_relation = ''
                                 limit :limit
                                """, sets)
                        .param("subjectType", type)
                        .param("limit", limit)
                        .query((rs, row) -> new ObjectRef(rs.getString("subject_type"), rs.getString("subject_id")))
                        .list();
            }

            @Override
            public List<Relationship> of(Collection<SubjectSet> sets, int limit) {
                return sets(IN_SETS + " limit :limit", sets)
                        .param("limit", limit)
                        .query((rs, row) -> relationship(rs))
                        .list();
            }

            private StatementSpec subjectSets(Collection<SubjectSet> sets) {
                return sets(" distinct on (r.subject_type, r.subject_id, r.subject_relation)", IN_SETS + """
                                   and r.subject_relation <> ''
                                 order by r.subject_type, r.subject_id, r.subject_relation limit :limit
                                """, sets);
            }

            private StatementSpec sets(String sql, Collection<SubjectSet> sets) {
                return sets("", sql, sets);
            }

            private StatementSpec sets(String distinct, String sql, Collection<SubjectSet> sets) {
                return jdbc.sql("select" + distinct + COLUMNS + sql)
                        .param("tenant", tenant)
                        .param("revision", state.revision())
                        .param("expired", time(state.expired()))
                        .param("types", column(sets, set -> set.object().type()))
                        .param("ids", column(sets, set -> set.object().id()))
                        .param("relations", column(sets, SubjectSet::relation));
            }
        };
    }

    /** The clock that decides what has expired. */
    Instant now() {
        return jdbc.sql("select clock_timestamp()")
                .query(OffsetDateTime.class)
                .single()
                .toInstant();
    }

    private static OffsetDateTime time(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    /** The database knows microseconds. */
    private static OffsetDateTime expiry(@Nullable Instant expiresAt) {
        return expiresAt == null ? OffsetDateTime.MAX : time(expiresAt.truncatedTo(ChronoUnit.MICROS));
    }

    private static <T> String[] column(Collection<T> all, Function<T, String> value) {
        return all.stream().map(value).toArray(String[]::new);
    }

    /** Whether it exists now. For writers, which hold the tenant. */
    boolean exists(long tenant, Relationship one) {
        return named(
                                "select count(*) from relationship" + THIS_ONE
                                        + " and expires_at > statement_timestamp()",
                                tenant,
                                one)
                        .query(Integer.class)
                        .single()
                == 1;
    }

    /** Makes room for a new row, and returns true, if the old one has expired or, if {@code always}, expires at another time. */
    boolean replace(long tenant, Relationship one, @Nullable Instant expiresAt, boolean always, long revision) {
        return named("update relationship set deleted_revision = :revision" + THIS_ONE + """
                 and (expires_at <= statement_timestamp() or (:always and expires_at <> :expiresAt))
                """, tenant, one)
                        .param("revision", revision)
                        .param("always", always)
                        .param("expiresAt", expiry(expiresAt))
                        .update()
                == 1;
    }

    /** Returns false if it exists already. */
    boolean add(long tenant, Relationship one, @Nullable Instant expiresAt, Cursor place) {
        return named("""
                        insert into relationship (tenant_id, object_type, object_id, relation, subject_type, subject_id,
                                                  subject_relation, created_revision, position, expires_at)
                        values (:tenant, :objectType, :objectId, :relation, :subjectType, :subjectId, :subjectRelation,
                                :revision, :position, :expiresAt)
                        on conflict (tenant_id, object_type, object_id, relation, subject_type, subject_id, subject_relation)
                              where deleted_revision = 9223372036854775807 do nothing
                        """, tenant, one)
                        .param("revision", place.revision())
                        .param("position", place.position())
                        .param("expiresAt", expiry(expiresAt))
                        .update()
                == 1;
    }

    /** Returns false if there is no such relationship. */
    boolean delete(long tenant, Relationship one, long revision) {
        return named("update relationship set deleted_revision = :revision" + THIS_ONE, tenant, one)
                        .param("revision", revision)
                        .update()
                == 1;
    }

    /** What exists now, in the order of creation, after the row {@code after}. Empty filters match everything. */
    List<Row> list(long tenant, Filter filter, Cursor after, int limit) {
        return jdbc.sql("select" + COLUMNS + """
                          from relationship r
                         where r.tenant_id = :tenant and r.deleted_revision = 9223372036854775807
                           and r.expires_at > statement_timestamp()
                           and (r.created_revision, r.position) > (:afterRevision, :afterPosition)
                           and (:objectType = '' or r.object_type = :objectType)
                           and (:objectId = '' or r.object_id = :objectId)
                           and (:relation = '' or r.relation = :relation)
                           and (:subjectType = '' or r.subject_type = :subjectType)
                           and (:subjectId = '' or r.subject_id = :subjectId)
                         order by r.created_revision, r.position limit :limit
                        """)
                .param("tenant", tenant)
                .param("afterRevision", after.revision())
                .param("afterPosition", after.position())
                .param("objectType", filter.objectType())
                .param("objectId", filter.objectId())
                .param("relation", filter.relation())
                .param("subjectType", filter.subjectType())
                .param("subjectId", filter.subjectId())
                .param("limit", limit)
                .query((rs, row) -> new Row(
                        new Cursor(rs.getLong("created_revision"), rs.getInt("position")),
                        relationship(rs),
                        expiresAt(rs)))
                .list();
    }

    /**
     * What the writes after {@code after} up to {@code last} did, in their order. Within a write deletions come first: a
     * relationship that got another end is deleted and created. Complete only if {@code after} is still readable.
     */
    public List<Recorded> changes(long tenant, long after, long last) {
        return jdbc.sql("""
                        select * from (
                            select created_revision as at, true as is_new, r.* from relationship r
                             where tenant_id = :tenant and created_revision > :after and created_revision <= :last
                            union all
                            select deleted_revision as at, false as is_new, r.* from relationship r
                             where tenant_id = :tenant and deleted_revision > :after and deleted_revision <= :last
                               and deleted_revision <> 9223372036854775807) change
                         order by at, is_new, created_revision, position
                        """)
                .param("tenant", tenant)
                .param("after", after)
                .param("last", last)
                .query((rs, row) ->
                        new Recorded(rs.getLong("at"), rs.getBoolean("is_new"), relationship(rs), expiresAt(rs)))
                .list();
    }

    @Override
    public void dropExpired(long tenant, long revision) {
        dropExpired(tenant, revision, Integer.MAX_VALUE);
    }

    /** Returns how many were deleted. The time is fixed for the statement, or the index on it could not be used. */
    int dropExpired(long tenant, long revision, int most) {
        return jdbc.sql("""
                        update relationship set deleted_revision = :revision
                         where tenant_id = :tenant and (created_revision, position) in (
                               select created_revision, position from relationship
                                where tenant_id = :tenant and deleted_revision = 9223372036854775807
                                  and expires_at <> 'infinity' and expires_at <= statement_timestamp()
                                order by expires_at limit :most)
                        """)
                .param("tenant", tenant)
                .param("revision", revision)
                .param("most", most)
                .update();
    }

    /** The tenants that have something that expired and still counts as the last state. */
    List<Long> withExpired() {
        return jdbc.sql("""
                        select t.id from tenant t where exists (
                            select from relationship r
                             where r.tenant_id = t.id and r.deleted_revision = 9223372036854775807
                               and r.expires_at <> 'infinity' and r.expires_at <= statement_timestamp())
                        """).query(Long.class).list();
    }

    @Override
    public List<Relationship> examples(long tenant, Instant expired) {
        // Jumps from one kind to the next in the index instead of reading every relationship.
        return jdbc.sql("""
                        with recursive kind as (
                            (select r.* from relationship r
                              where r.tenant_id = :tenant and r.deleted_revision = 9223372036854775807
                                and r.expires_at > :expired
                              order by r.object_type, r.relation, r.subject_type, r.subject_relation limit 1)
                            union all
                            select following.*
                              from kind k cross join lateral (
                                select r.* from relationship r
                                 where r.tenant_id = :tenant and r.deleted_revision = 9223372036854775807
                                and r.expires_at > :expired
                                   and (r.object_type, r.relation, r.subject_type, r.subject_relation)
                                     > (k.object_type, k.relation, k.subject_type, k.subject_relation)
                                 order by r.object_type, r.relation, r.subject_type, r.subject_relation limit 1
                              ) following
                        )
                        select""" + COLUMNS + "from kind r")
                .param("tenant", tenant)
                .param("expired", time(expired))
                .query((rs, row) -> relationship(rs))
                .list();
    }

    private StatementSpec named(String sql, long tenant, Relationship one) {
        ObjectRef object = one.resource().object();
        return subject(
                jdbc.sql(sql)
                        .param("tenant", tenant)
                        .param("objectType", object.type())
                        .param("objectId", object.id())
                        .param("relation", one.resource().relation()),
                one.subject());
    }

    private static StatementSpec subject(StatementSpec statement, Subject subject) {
        return statement
                .param("subjectType", subject.object().type())
                .param("subjectId", subject.object().id())
                .param(
                        "subjectRelation",
                        subject.set().map(SubjectSet::relation).orElse(""));
    }

    private static @Nullable Instant expiresAt(ResultSet rs) throws SQLException {
        OffsetDateTime time = rs.getObject("expires_at", OffsetDateTime.class);
        return time.equals(OffsetDateTime.MAX) ? null : time.toInstant();
    }

    private static Relationship relationship(ResultSet rs) throws SQLException {
        ObjectRef subject = new ObjectRef(rs.getString("subject_type"), rs.getString("subject_id"));
        String relation = rs.getString("subject_relation");
        return new Relationship(
                new SubjectSet(
                        new ObjectRef(rs.getString("object_type"), rs.getString("object_id")),
                        rs.getString("relation")),
                relation.isEmpty()
                        ? new Subject.One(subject)
                        : new Subject.Everybody(new SubjectSet(subject, relation)));
    }
}
