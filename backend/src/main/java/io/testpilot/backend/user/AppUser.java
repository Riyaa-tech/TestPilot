package io.testpilot.backend.user;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.io.Serializable;
import java.util.Collection;
import java.util.List;

/** A signed-in TestPilot user (kept in the HTTP session). Every user signed in with GitHub. */
public record AppUser(long id, String username, String email, Long githubId, String githubLogin)
        implements Serializable {

    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_USER"));
    }
}
