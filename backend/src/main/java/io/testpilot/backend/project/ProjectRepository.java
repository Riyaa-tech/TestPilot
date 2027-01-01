package io.testpilot.backend.project;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class ProjectRepository {

    static final RowMapper<Project> ROW = (rs, i) -> new Project(rs.getLong("id"), rs.getLong("owner_id"),
            rs.getString("name"), rs.getString("repo_owner"), rs.getString("repo_name"),
            rs.getString("default_branch"), rs.getString("token_hint"), rs.getObject("created_at", OffsetDateTime.class),
            rs.getString("workflow_status"), rs.getString("workflow_url"),
            rs.getObject("workflow_updated_at", OffsetDateTime.class));

    private final JdbcClient db;

    public ProjectRepository(JdbcClient db) {
        this.db = db;
    }

    public Project create(long ownerId, String name, String repoOwner, String repoName, String branch, String token) {
        long id = db.sql("""
                        insert into projects (owner_id, name, repo_owner, repo_name, default_branch, token_hash, token_hint)
                        values (:o, :n, :ro, :rn, :b, :h, :hint) returning id""")
                .param("o", ownerId).param("n", name).param("ro", repoOwner).param("rn", repoName).param("b", branch)
                .param("h", ProjectTokens.hash(token)).param("hint", ProjectTokens.hint(token))
                .query(Long.class).single();
        return find(id).orElseThrow();
    }

    public boolean exists(long ownerId, String repoOwner, String repoName) {
        return db.sql("""
                        select count(*) from projects where owner_id = :o
                        and lower(repo_owner) = lower(:ro) and lower(repo_name) = lower(:rn)""")
                .param("o", ownerId).param("ro", repoOwner).param("rn", repoName).query(Long.class).single() > 0;
    }

    public Optional<Project> find(long id) {
        return db.sql("select * from projects where id = :id").param("id", id).query(ROW).optional();
    }

    public Optional<Project> findForOwner(long id, long ownerId) {
        return db.sql("select * from projects where id = :id and owner_id = :o")
                .param("id", id).param("o", ownerId).query(ROW).optional();
    }

    public Optional<Project> findByToken(String token) {
        return db.sql("select * from projects where token_hash = :h").param("h", ProjectTokens.hash(token))
                .query(ROW).optional();
    }

    public List<Project> listForOwner(long ownerId) {
        return db.sql("select * from projects where owner_id = :o order by name").param("o", ownerId).query(ROW).list();
    }

    /** Per project: number of updates and the time of the latest one. */
    public Map<Long, Object[]> stats(long ownerId) {
        Map<Long, Object[]> out = new java.util.HashMap<>();
        db.sql("""
                        select p.id, count(u.id) as n, max(u.received_at) as last
                        from projects p left join updates u on u.project_id = p.id
                        where p.owner_id = :o group by p.id""")
                .param("o", ownerId)
                .query((rs, i) -> out.put(rs.getLong("id"),
                        new Object[] {rs.getLong("n"), rs.getObject("last", OffsetDateTime.class)}))
                .list();
        return out;
    }

    public void rotateToken(long id, String token) {
        db.sql("update projects set token_hash = :h, token_hint = :hint where id = :id")
                .param("h", ProjectTokens.hash(token)).param("hint", ProjectTokens.hint(token)).param("id", id).update();
    }

    /** Every project for a repository (several users can add the same one). Oldest first. */
    public List<Project> findByRepository(String repoOwner, String repoName) {
        return db.sql("""
                        select * from projects where lower(repo_owner) = lower(:ro) and lower(repo_name) = lower(:rn)
                        order by id""")
                .param("ro", repoOwner).param("rn", repoName).query(ROW).list();
    }

    public void setWorkflow(long id, String status, String url) {
        db.sql("update projects set workflow_status = :s, workflow_url = :u, workflow_updated_at = now() where id = :id")
                .param("s", status).param("u", url).param("id", id).update();
    }

    public void delete(long id) {
        db.sql("delete from projects where id = :id").param("id", id).update();
    }
}
