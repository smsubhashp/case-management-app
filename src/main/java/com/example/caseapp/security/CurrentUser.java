package com.example.caseapp.security;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Set;
import java.util.stream.Collectors;

/** Identity of the authenticated user, taken server-side from Spring Security. */
public record CurrentUser(String username, Set<String> roles) {

    public static CurrentUser get() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            throw new IllegalStateException("No authenticated user");
        }
        Set<String> roles = auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(a -> a.startsWith("ROLE_"))
                .map(a -> a.substring(5))
                .collect(Collectors.toUnmodifiableSet());
        return new CurrentUser(auth.getName(), roles);
    }

    /** Identity used by the integration service (BRD 4.4). */
    public static CurrentUser system() {
        return new CurrentUser("system", Set.of("SYSTEM"));
    }

    public boolean has(String role) {
        return roles.contains(role);
    }
}
