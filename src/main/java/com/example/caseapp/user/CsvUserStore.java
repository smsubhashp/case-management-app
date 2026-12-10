package com.example.caseapp.user;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVPrinter;
import org.apache.commons.csv.CSVRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.stream.Collectors;

/**
 * Users are maintained in a CSV file (default {@code ./data/users.csv}).
 * <pre>username,password,full_name,email,roles,enabled</pre>
 * {@code password} is a Spring Security encoded hash (e.g. {@code {bcrypt}$2a$...}),
 * {@code roles} is a {@code |}-separated list of {@link Role} names.
 * The file is re-read automatically when it is edited outside the application.
 */
@Component
public class CsvUserStore {

    private static final Logger log = LoggerFactory.getLogger(CsvUserStore.class);
    private static final String[] HEADER = {"username", "password", "full_name", "email", "roles", "enabled"};

    private final Path csvPath;
    private final String seedPassword;
    private final PasswordEncoder passwordEncoder;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    private Map<String, AppUser> users = new LinkedHashMap<>();
    private FileTime loadedModifiedTime;

    public CsvUserStore(@Value("${app.users.csv-path:./data/users.csv}") String csvPath,
                        @Value("${app.users.seed-password:ChangeMe@123}") String seedPassword,
                        PasswordEncoder passwordEncoder) {
        this.csvPath = Path.of(csvPath).toAbsolutePath().normalize();
        this.seedPassword = seedPassword;
        this.passwordEncoder = passwordEncoder;
    }

    @PostConstruct
    void init() throws IOException {
        if (!Files.exists(csvPath)) {
            seed();
        }
        reload();
        log.info("Loaded {} users from {}", users.size(), csvPath);
    }

    public Path getCsvPath() {
        return csvPath;
    }

    public Optional<AppUser> find(String username) {
        if (username == null) return Optional.empty();
        refreshIfChanged();
        lock.readLock().lock();
        try {
            return Optional.ofNullable(users.get(username.toLowerCase(Locale.ROOT)));
        } finally {
            lock.readLock().unlock();
        }
    }

    public List<AppUser> findAll() {
        refreshIfChanged();
        lock.readLock().lock();
        try {
            return users.values().stream().sorted(Comparator.comparing(AppUser::username)).toList();
        } finally {
            lock.readLock().unlock();
        }
    }

    public List<AppUser> findByRole(Role role) {
        return findAll().stream().filter(u -> u.enabled() && u.hasRole(role)).toList();
    }

    /** Insert or replace a user and persist the whole file atomically. */
    public void save(AppUser user) {
        lock.writeLock().lock();
        try {
            Map<String, AppUser> copy = new LinkedHashMap<>(users);
            copy.put(user.username().toLowerCase(Locale.ROOT), user);
            write(copy);
            users = copy;
        } finally {
            lock.writeLock().unlock();
        }
    }

    public void delete(String username) {
        lock.writeLock().lock();
        try {
            Map<String, AppUser> copy = new LinkedHashMap<>(users);
            copy.remove(username.toLowerCase(Locale.ROOT));
            write(copy);
            users = copy;
        } finally {
            lock.writeLock().unlock();
        }
    }

    // ------------------------------------------------------------------

    private void seed() throws IOException {
        String hash = passwordEncoder.encode(seedPassword);
        Map<String, AppUser> seed = new LinkedHashMap<>();
        seed.put("sysadmin", new AppUser("sysadmin", hash, "System Administrator", "sysadmin@example.com", EnumSet.of(Role.USER_ADMIN), true));
        seed.put("admin1", new AppUser("admin1", hash, "Asha Admin", "admin1@example.com", EnumSet.of(Role.CASE_ADMIN), true));
        seed.put("admin2", new AppUser("admin2", hash, "Ravi Admin", "admin2@example.com", EnumSet.of(Role.CASE_ADMIN), true));
        seed.put("approver1", new AppUser("approver1", hash, "Farah First-Approver", "approver1@example.com", EnumSet.of(Role.FIRST_APPROVER), true));
        seed.put("approver2", new AppUser("approver2", hash, "Sam Second-Approver", "approver2@example.com", EnumSet.of(Role.SECOND_APPROVER), true));
        write(seed);
        log.warn("Created {} with demo users (password from app.users.seed-password). Change these passwords!", csvPath);
    }

    private void refreshIfChanged() {
        try {
            FileTime current = Files.getLastModifiedTime(csvPath);
            if (loadedModifiedTime == null || current.compareTo(loadedModifiedTime) > 0) {
                reload();
            }
        } catch (IOException e) {
            log.error("Cannot read users CSV {}: {}", csvPath, e.getMessage());
        }
    }

    private void reload() throws IOException {
        lock.writeLock().lock();
        try (Reader reader = Files.newBufferedReader(csvPath, StandardCharsets.UTF_8);
             CSVParser parser = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true)
                     .setIgnoreEmptyLines(true).setTrim(true).build().parse(reader)) {
            Map<String, AppUser> loaded = new LinkedHashMap<>();
            for (CSVRecord r : parser) {
                String username = r.get("username");
                if (username == null || username.isBlank() || username.startsWith("#")) continue;
                Set<Role> roles = Arrays.stream(r.get("roles").split("\\|"))
                        .map(String::trim).filter(s -> !s.isEmpty())
                        .map(s -> {
                            try {
                                return Role.valueOf(s.toUpperCase(Locale.ROOT));
                            } catch (IllegalArgumentException ex) {
                                log.warn("Unknown role '{}' for user {} ignored", s, username);
                                return null;
                            }
                        })
                        .filter(Objects::nonNull)
                        .collect(Collectors.toCollection(() -> EnumSet.noneOf(Role.class)));
                loaded.put(username.toLowerCase(Locale.ROOT), new AppUser(username.toLowerCase(Locale.ROOT),
                        r.get("password"), r.get("full_name"), r.get("email"), roles,
                        Boolean.parseBoolean(r.get("enabled"))));
            }
            users = loaded;
            loadedModifiedTime = Files.getLastModifiedTime(csvPath);
        } finally {
            lock.writeLock().unlock();
        }
    }

    private void write(Map<String, AppUser> data) {
        try {
            Files.createDirectories(csvPath.getParent());
            Path tmp = Files.createTempFile(csvPath.getParent(), "users", ".csv.tmp");
            try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8);
                 CSVPrinter printer = new CSVPrinter(w, CSVFormat.DEFAULT.builder().setHeader(HEADER).build())) {
                for (AppUser u : data.values()) {
                    printer.printRecord(u.username(), u.passwordHash(), u.fullName(), u.email(),
                            u.roles().stream().map(Enum::name).collect(Collectors.joining("|")), u.enabled());
                }
            }
            Files.move(tmp, csvPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            loadedModifiedTime = Files.getLastModifiedTime(csvPath);
        } catch (IOException e) {
            throw new IllegalStateException("Could not write users CSV " + csvPath, e);
        }
    }
}
