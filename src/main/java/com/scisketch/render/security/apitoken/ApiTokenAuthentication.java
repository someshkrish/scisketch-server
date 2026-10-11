package com.scisketch.render.security.apitoken;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * The principal for a request authenticated by an API token. The principal is the user id (so
 * {@code @AuthenticationPrincipal String userId} works unchanged in every controller) and the
 * authorities are ROLE_USER plus one SCOPE_* per granted scope -- never ROLE_ADMIN/ROLE_INTERNAL.
 */
public class ApiTokenAuthentication extends UsernamePasswordAuthenticationToken {
    private final String tokenId;
    private final String tokenName;
    private final Set<String> scopes;

    public ApiTokenAuthentication(String userId, String tokenId, String tokenName, Set<String> scopes) {
        super(userId, null, authoritiesFor(scopes));
        this.tokenId = tokenId;
        this.tokenName = tokenName;
        this.scopes = Collections.unmodifiableSet(scopes);
    }

    private static List<SimpleGrantedAuthority> authoritiesFor(Set<String> scopes) {
        List<SimpleGrantedAuthority> authorities = new ArrayList<>();
        authorities.add(new SimpleGrantedAuthority("ROLE_USER"));
        scopes.forEach(s -> authorities.add(new SimpleGrantedAuthority("SCOPE_" + s)));
        return authorities;
    }

    public String getTokenId() { return tokenId; }

    public String getTokenName() { return tokenName; }

    public Set<String> getScopes() { return scopes; }
}
