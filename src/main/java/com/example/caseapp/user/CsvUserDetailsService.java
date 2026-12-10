package com.example.caseapp.user;

import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/** Spring Security user lookup backed by the CSV user store. */
@Service
public class CsvUserDetailsService implements UserDetailsService {

    private final CsvUserStore store;

    public CsvUserDetailsService(CsvUserStore store) {
        this.store = store;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        AppUser u = store.find(username).orElseThrow(() -> new UsernameNotFoundException("Unknown user"));
        return User.withUsername(u.username())
                .password(u.passwordHash())
                .disabled(!u.enabled())
                .authorities(u.roles().stream().map(r -> new SimpleGrantedAuthority(r.authority())).toList())
                .build();
    }
}
