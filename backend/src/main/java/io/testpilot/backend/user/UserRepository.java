package io.testpilot.backend.user;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class UserRepository {

    private static final RowMapper<AppUser> ROW = (rs, i) -> new AppUser(rs.getLong("id"), rs.getString("username"),
            rs.getString("email"), (Long) rs.getObject("github_id"), rs.getString("github_login"));

    private final JdbcClient db;

    public UserRepository(JdbcClient db) {
        this.db = db;
    }

    public Optional<AppUser> findById(long id) {
        return db.sql("select * from users where id = :id").param("id", id).query(ROW).optional();
    }

    public Optional<AppUser> findByGithubId(long githubId) {
        return db.sql("select * from users where github_id = :g").param("g", githubId).query(ROW).optional();
    }

    public boolean usernameTaken(String username) {
        return db.sql("select count(*) from users where lower(username) = lower(:u)").param("u", username)
                .query(Long.class).single() > 0;
    }

    public boolean emailTaken(String email) {
        return db.sql("select count(*) from users where lower(email) = lower(:e)").param("e", email)
                .query(Long.class).single() > 0;
    }

    public AppUser create(String username, String email, long githubId, String githubLogin) {
        long id = db.sql("""
                        insert into users (username, email, github_id, github_login)
                        values (:u, :e, :g, :gl) returning id""")
                .param("u", username).param("e", email).param("g", githubId).param("gl", githubLogin)
                .query(Long.class).single();
        return findById(id).orElseThrow();
    }

    /** Keeps the GitHub login up to date (it can be renamed on GitHub; the id never changes). */
    public AppUser updateGithubLogin(long userId, String githubLogin) {
        db.sql("update users set github_login = :gl where id = :id").param("gl", githubLogin).param("id", userId).update();
        return findById(userId).orElseThrow();
    }
}
