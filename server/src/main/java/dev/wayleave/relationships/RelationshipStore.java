package dev.wayleave.relationships;

import dev.wayleave.domain.ObjectRef;
import dev.wayleave.domain.Relationship;
import dev.wayleave.domain.Relationships;
import dev.wayleave.domain.Subject;
import dev.wayleave.domain.SubjectSet;
import dev.wayleave.schemas.StoredShapes;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Repository;

/** Every query names the tenant. */
@Repository
public class RelationshipStore implements StoredShapes {

    /** A relationship with its place in the list. */
    record Row(long id, Relationship relationship) {}

    private static final String COLUMNS =
            " r.id, r.object_type, r.object_id, r.relation, r.subject_type, r.subject_id, r.subject_relation ";

    private static final String THIS_ONE = """
             where tenant_id = :tenant and object_type = :objectType and object_id = :objectId and relation = :relation
               and subject_type = :subjectType and subject_id = :subjectId and subject_relation = :subjectRelation
               and deleted_revision is null
            """;

    private static final String IN_SETS = """
              from unnest(cast(:types as text[]), cast(:ids as text[]), cast(:relations as text[])) as s (type, id, relation)
              join relationship r on r.tenant_id = :tenant and r.object_type = s.type and r.object_id = s.id
                   and r.relation = s.relation
             where r.created_revision <= :revision and (r.deleted_revision is null or r.deleted_revision > :revision)
            """;

    private final JdbcClient jdbc;

    RelationshipStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The state at a revision. It stays the same whatever is written later. */
    public Relationships at(long tenant, long revision) {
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
                return sets(IN_SETS + " and r.subject_relation <> '' limit :limit", sets)
                        .param("limit", limit)
                        .query((rs, row) -> relationship(rs))
                        .list();
            }

            private StatementSpec sets(String sql, Collection<SubjectSet> sets) {
                return jdbc.sql("select" + COLUMNS + sql)
                        .param("tenant", tenant)
                        .param("revision", revision)
                        .param("types", column(sets, set -> set.object().type()))
                        .param("ids", column(sets, set -> set.object().id()))
                        .param("relations", column(sets, SubjectSet::relation));
            }
        };
    }

    private static String[] column(Collection<SubjectSet> sets, Function<SubjectSet, String> value) {
        return sets.stream().map(value).toArray(String[]::new);
    }

    /** Whether it exists now. For writers, which hold the tenant. */
    boolean exists(long tenant, Relationship one) {
        return named("select count(*) from relationship" + THIS_ONE, tenant, one)
                        .query(Integer.class)
                        .single()
                == 1;
    }

    /** Returns false if it exists already. */
    boolean add(long tenant, Relationship one, long revision) {
        return named("""
                        insert into relationship (tenant_id, object_type, object_id, relation, subject_type, subject_id,
                                                  subject_relation, created_revision)
                        values (:tenant, :objectType, :objectId, :relation, :subjectType, :subjectId, :subjectRelation,
                                :revision)
                        on conflict (tenant_id, object_type, object_id, relation, subject_type, subject_id, subject_relation)
                              where deleted_revision is null do nothing
                        """, tenant, one).param("revision", revision).update() == 1;
    }

    /** Returns false if there is no such relationship. */
    boolean delete(long tenant, Relationship one, long revision) {
        return named("update relationship set deleted_revision = :revision" + THIS_ONE, tenant, one)
                        .param("revision", revision)
                        .update()
                == 1;
    }

    /** What exists now, in the order of creation, after the row {@code after}. Empty filters match everything. */
    List<Row> list(long tenant, Filter filter, long after, int limit) {
        return jdbc.sql("select" + COLUMNS + """
                          from relationship r
                         where r.tenant_id = :tenant and r.deleted_revision is null and r.id > :after
                           and (:objectType = '' or r.object_type = :objectType)
                           and (:objectId = '' or r.object_id = :objectId)
                           and (:relation = '' or r.relation = :relation)
                           and (:subjectType = '' or r.subject_type = :subjectType)
                           and (:subjectId = '' or r.subject_id = :subjectId)
                         order by r.id limit :limit
                        """)
                .param("tenant", tenant)
                .param("after", after)
                .param("objectType", filter.objectType())
                .param("objectId", filter.objectId())
                .param("relation", filter.relation())
                .param("subjectType", filter.subjectType())
                .param("subjectId", filter.subjectId())
                .param("limit", limit)
                .query((rs, row) -> new Row(rs.getLong("id"), relationship(rs)))
                .list();
    }

    @Override
    public List<Relationship> examples(long tenant) {
        return jdbc.sql("""
                        select distinct on (r.object_type, r.relation, r.subject_type, r.subject_relation)
                        """ + COLUMNS + """
                          from relationship r where r.tenant_id = :tenant and r.deleted_revision is null
                         order by r.object_type, r.relation, r.subject_type, r.subject_relation, r.id
                        """)
                .param("tenant", tenant)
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
