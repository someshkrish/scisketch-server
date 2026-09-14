package com.scisketch.render.service;

import com.scisketch.render.repository.UsersRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Resolves the caller's currently active org for the request in flight. Reads
 * the {@code activeOrgId} JWT claim {@code SecurityFilter} already stashes on
 * the {@code Authentication} details — no principal-type change needed, so the
 * ~15+ controllers using {@code @AuthenticationPrincipal String userId} are
 * untouched. Falls back to a DB lookup of the user's {@code lastActiveOrgId}
 * for sessions issued before this claim existed.
 */
@Component
public class CurrentOrgResolver {
    private final UsersRepository usersRepository;

    public CurrentOrgResolver(UsersRepository usersRepository) {
        this.usersRepository = usersRepository;
    }

    public String resolve(String userId) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getDetails() instanceof Map<?, ?> claims) {
            Object activeOrgId = claims.get("activeOrgId");
            if (activeOrgId instanceof String orgId && !orgId.isBlank()) {
                return orgId;
            }
        }
        return usersRepository.findById(userId)
                .map(user -> user.getLastActiveOrg() != null ? user.getLastActiveOrg().getId() : null)
                .orElse(null);
    }
}
