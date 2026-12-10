package com.example.caseapp.rules;

import org.kie.api.KieBase;
import org.kie.api.builder.Message;
import org.kie.api.builder.Results;
import org.kie.api.definition.KiePackage;
import org.kie.api.io.ResourceType;
import org.kie.api.runtime.KieSession;
import org.kie.internal.io.ResourceFactory;
import org.kie.internal.utils.KieHelper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Loads every {@code *.drl} file from the rules folder ({@code app.rules.dir}, default {@code ./rules}),
 * compiles them into one Drools KieBase at runtime and watches the folder: adding, editing or deleting a
 * DRL file recompiles the rules within {@code app.rules.reload-interval-ms}. No rebuild or restart.
 * <p>
 * If the new set does not compile, the previously active rules stay in use and the errors are reported
 * (see {@link #status()}), so a typo never leaves the system without rules.
 */
@Component
public class RuleRepository {

    private static final Logger log = LoggerFactory.getLogger(RuleRepository.class);

    public record RuleFile(String name, long sizeBytes, Instant lastModified) {
    }

    public record Status(Path folder, List<RuleFile> files, List<String> ruleNames, Instant loadedAt,
                         List<String> errors, Instant lastAttemptAt, long version) {
        public boolean healthy() {
            return errors.isEmpty() && !ruleNames.isEmpty();
        }
    }

    private final Path folder;
    private volatile KieBase kieBase;
    private volatile Status status;
    private volatile String fingerprint = "";
    private final List<Runnable> listeners = new ArrayList<>();

    public RuleRepository(@Value("${app.rules.dir:./rules}") String folder) {
        this.folder = Path.of(folder).toAbsolutePath().normalize();
        this.status = new Status(this.folder, List.of(), List.of(), null, List.of("Rules not loaded yet"), null, 0);
    }

    @PostConstruct
    void init() {
        reload("startup");
    }

    /** Polls the folder; cheap (file names, sizes and timestamps only). */
    @Scheduled(fixedDelayString = "${app.rules.reload-interval-ms:3000}", initialDelay = 3000)
    public void watch() {
        if (!fingerprint.equals(fingerprint(listFiles()))) {
            reload("file change detected");
        }
    }

    public void onReload(Runnable listener) {
        listeners.add(listener);
    }

    /** Compiles all DRL files now. Returns the resulting status. */
    public synchronized Status reload(String trigger) {
        List<Path> files = listFiles();
        String fp = fingerprint(files);
        List<RuleFile> fileInfo = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        KieHelper helper = new KieHelper();
        for (Path f : files) {
            try {
                byte[] bytes = Files.readAllBytes(f);
                fileInfo.add(new RuleFile(folder.relativize(f).toString().replace('\\', '/'), bytes.length,
                        Files.getLastModifiedTime(f).toInstant()));
                helper.addResource(ResourceFactory.newByteArrayResource(bytes)
                        .setSourcePath(folder.relativize(f).toString().replace('\\', '/')), ResourceType.DRL);
            } catch (IOException e) {
                errors.add(f.getFileName() + ": cannot read file - " + e.getMessage());
            }
        }
        if (files.isEmpty()) {
            errors.add("No *.drl files found in " + folder + ". Every action is denied until rules are added.");
        }
        KieBase built = null;
        if (errors.isEmpty()) {
            try {
                Results results = helper.verify();
                results.getMessages(Message.Level.ERROR).forEach(m ->
                        errors.add((m.getPath() == null ? "" : m.getPath() + " line " + m.getLine() + ": ") + m.getText().trim()));
                if (errors.isEmpty()) {
                    built = helper.build();
                }
            } catch (RuntimeException e) {
                errors.add("Compilation failed: " + e.getMessage());
            }
        }
        fingerprint = fp;
        if (built != null) {
            kieBase = built;
            List<String> names = new ArrayList<>();
            for (KiePackage p : built.getKiePackages()) {
                p.getRules().forEach(r -> names.add(r.getName()));
            }
            names.sort(String::compareTo);
            status = new Status(folder, fileInfo, names, Instant.now(), List.of(), Instant.now(), status.version() + 1);
            log.info("Rules loaded ({}): {} rule(s) from {} file(s) in {}", trigger, names.size(), files.size(), folder);
            listeners.forEach(Runnable::run);
        } else {
            status = new Status(folder, fileInfo, status.ruleNames(), status.loadedAt(), List.copyOf(errors),
                    Instant.now(), status.version());
            log.error("Rules NOT reloaded ({}); keeping previous rules. Errors: {}", trigger, errors);
        }
        return status;
    }

    /** Inserts the fact and fires all rules in a fresh, short-lived session. */
    public void evaluate(Object fact) {
        KieBase kb = kieBase;
        if (kb == null) {
            return; // no rules compiled yet: caller applies default-deny
        }
        KieSession session = kb.newKieSession();
        try {
            session.insert(fact);
            session.fireAllRules();
        } finally {
            session.dispose();
        }
    }

    public Status status() {
        return status;
    }

    private List<Path> listFiles() {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> s = Files.walk(folder)) {
            return s.filter(p -> !insideHiddenDir(p)
                            && Files.isRegularFile(p) && p.getFileName().toString().toLowerCase().endsWith(".drl"))
                    .sorted().toList();
        } catch (IOException e) {
            log.warn("Cannot list rules folder {}: {}", folder, e.getMessage());
            return List.of();
        }
    }

    /**
     * A Kubernetes ConfigMap volume contains the files twice: as symlinks at the top and inside hidden
     * {@code ..data} / {@code ..2026_..} directories. Only the top-level entries count.
     */
    private boolean insideHiddenDir(Path p) {
        for (Path part : folder.relativize(p)) {
            if (part.toString().startsWith("..")) {
                return true;
            }
        }
        return false;
    }

    private static String fingerprint(List<Path> files) {
        StringBuilder sb = new StringBuilder();
        for (Path f : files) {
            try {
                sb.append(f).append('|').append(Files.size(f)).append('|').append(Files.getLastModifiedTime(f).toMillis()).append(';');
            } catch (IOException e) {
                sb.append(f).append("|?;");
            }
        }
        return sb.toString();
    }
}
