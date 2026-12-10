package com.example.caseapp.user;

import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

/** One row of users.csv. */
public record AppUser(String username, String passwordHash, String fullName, String email,
                      Set<Role> roles, boolean enabled) {

    public AppUser {
        roles = roles == null || roles.isEmpty() ? EnumSet.noneOf(Role.class) : EnumSet.copyOf(roles);
    }

    public AppUser withPasswordHash(String hash) {
        return new AppUser(username, hash, fullName, email, roles, enabled);
    }

    public boolean hasRole(Role role) {
        return roles.contains(role);
    }

    public String rolesLabel() {
        return roles.stream().map(Role::getLabel).collect(Collectors.joining(", "));
    }
}
