package io.testpilot.backend.user;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public class UserRepository {

    private static final RowMapper<AppUser> ROW = (rs, i) -> new AppUser(rs.getLong("id"), rs.getString("username"),
            rs.getString("email"), rs.getString("password_hash"), (Long) rs.getObject("github_id"),
            rs.getString("github_login"));

    private final JdbcClient db;

    public UserRepository(JdbcClient db) {
        this.db = db;
    }

    public Optional<AppUser> findByLogin(String usernameOrEmail) {
        return db.sql("select * from users where lower(username) = lower(:v) or lower(email) = lower(:v)")
                .param("v", usernameOrEmail).query(ROW).optional();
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

    public AppUser create(String username, String email, String passwordHash, Long githubId, String githubLogin) {
        long id = db.sql("""
                        insert into users (username, email, password_hash, github_id, github_login)
                        values (:u, :e, :p, :g, :gl) returning id""")
                .param("u", username).param("e", email).param("p", passwordHash).param("g", githubId)
                .param("gl", githubLogin).query(Long.class).single();
        return findById(id).orElseThrow();
    }

    public AppUser linkGithub(long userId, long githubId, String githubLogin) {
        db.sql("update users set github_id = :g, github_login = :gl where id = :id")
                .param("g", githubId).param("gl", githubLogin).param("id", userId).update();
        return findById(userId).orElseThrow();
    }
}
