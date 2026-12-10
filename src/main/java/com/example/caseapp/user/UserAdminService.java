package com.example.caseapp.user;

import com.example.caseapp.audit.AuditService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** User maintenance (FR-15) - all changes are written back to users.csv. */
@Service
public class UserAdminService {

    private static final Pattern USERNAME = Pattern.compile("^[a-z0-9._-]{3,40}$");

    private final CsvUserStore store;
    private final PasswordEncoder encoder;
    private final AuditService audit;

    public UserAdminService(CsvUserStore store, PasswordEncoder encoder, AuditService audit) {
        this.store = store;
        this.encoder = encoder;
        this.audit = audit;
    }

    @PreAuthorize("hasRole('USER_ADMIN')")
    public List<AppUser> list() {
        return store.findAll();
    }

    @PreAuthorize("hasRole('USER_ADMIN')")
    public AppUser get(String username) {
        return store.find(username).orElseThrow(() -> new IllegalArgumentException("User not found: " + username));
    }

    @PreAuthorize("hasRole('USER_ADMIN')")
    public void create(String actor, String username, String password, String fullName, String email,
                       Set<Role> roles, boolean enabled) {
        String u = normalize(username);
        if (!USERNAME.matcher(u).matches()) {
            throw new IllegalArgumentException("Username must be 3-40 chars: lowercase letters, digits, '.', '_' or '-'.");
        }
        if (store.find(u).isPresent()) {
            throw new IllegalArgumentException("User '" + u + "' already exists.");
        }
        validatePassword(password);
        requireRoles(roles);
        store.save(new AppUser(u, encoder.encode(password), clean(fullName), clean(email), roles, enabled));
        audit.record(null, actor, "USER_CREATED", "User " + u + " created with roles " + roles);
    }

    @PreAuthorize("hasRole('USER_ADMIN')")
    public void update(String actor, String username, String fullName, String email, Set<Role> roles, boolean enabled) {
        AppUser existing = get(username);
        requireRoles(roles);
        if (existing.username().equals(actor) && (!enabled || !roles.contains(Role.USER_ADMIN))) {
            throw new IllegalArgumentException("You cannot disable yourself or remove your own USER_ADMIN role.");
        }
        store.save(new AppUser(existing.username(), existing.passwordHash(), clean(fullName), clean(email), roles, enabled));
        audit.record(null, actor, "USER_UPDATED", "User " + existing.username() + " roles=" + roles + " enabled=" + enabled);
    }

    @PreAuthorize("hasRole('USER_ADMIN')")
    public void resetPassword(String actor, String username, String newPassword) {
        AppUser existing = get(username);
        validatePassword(newPassword);
        store.save(existing.withPasswordHash(encoder.encode(newPassword)));
        audit.record(null, actor, "USER_PASSWORD_RESET", "Password reset for " + existing.username());
    }

    @PreAuthorize("hasRole('USER_ADMIN')")
    public void delete(String actor, String username) {
        AppUser existing = get(username);
        if (existing.username().equals(actor)) {
            throw new IllegalArgumentException("You cannot delete your own account.");
        }
        store.delete(existing.username());
        audit.record(null, actor, "USER_DELETED", "User " + existing.username() + " deleted");
    }

    /** Any authenticated user can change their own password. */
    public void changeOwnPassword(String username, String currentPassword, String newPassword) {
        AppUser existing = store.find(username).orElseThrow();
        if (!encoder.matches(currentPassword, existing.passwordHash())) {
            throw new IllegalArgumentException("Current password is incorrect.");
        }
        validatePassword(newPassword);
        store.save(existing.withPasswordHash(encoder.encode(newPassword)));
        audit.record(null, username, "PASSWORD_CHANGED", "User changed own password");
    }

    private static void validatePassword(String p) {
        if (p == null || p.length() < 8 || !p.matches(".*[A-Za-z].*") || !p.matches(".*\\d.*")) {
            throw new IllegalArgumentException("Password must be at least 8 characters and contain letters and digits.");
        }
    }

    private static void requireRoles(Set<Role> roles) {
        if (roles == null || roles.isEmpty()) {
            throw new IllegalArgumentException("Select at least one role.");
        }
    }

    private static String normalize(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    private static String clean(String s) {
        return s == null ? "" : s.trim();
    }
}
