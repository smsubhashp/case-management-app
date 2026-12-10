package com.example.caseapp.archive;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Stand-in for the third-party archive. Writes each package to {@code ./data/archive/<ref>/}
 * (metadata.json + documents). Idempotent on the request key. Failures can be simulated with
 * {@code app.archive.simulated.failure-rate} and {@code app.archive.simulated.fail-first-attempts}.
 * Replace with a real HTTP/SOAP/CMIS client implementing {@link ArchiveClient}.
 */
@Component
public class SimulatedArchiveClient implements ArchiveClient {

    private static final Logger log = LoggerFactory.getLogger(SimulatedArchiveClient.class);

    private final Path root;
    private final double failureRate;
    private final int failFirstAttempts;
    private final AtomicInteger outageRemaining = new AtomicInteger();
    private final Map<String, String> referencesByKey = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> attemptsByKey = new ConcurrentHashMap<>();
    private final ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule())
            .enable(SerializationFeature.INDENT_OUTPUT).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    public SimulatedArchiveClient(@Value("${app.archive.simulated.folder:./data/archive}") String folder,
                                  @Value("${app.archive.simulated.failure-rate:0.0}") double failureRate,
                                  @Value("${app.archive.simulated.fail-first-attempts:0}") int failFirstAttempts) {
        this.root = Path.of(folder).toAbsolutePath().normalize();
        this.failureRate = failureRate;
        this.failFirstAttempts = failFirstAttempts;
    }

    @Override
    public synchronized ArchiveResponse submit(ArchiveRequest req) throws ArchiveException {
        String existing = referencesByKey.get(req.idempotencyKey());
        if (existing != null) {
            log.info("Archive: duplicate request {} -> existing reference {}", req.idempotencyKey(), existing);
            return new ArchiveResponse(existing, Instant.now(), true);
        }
        int attempt = attemptsByKey.computeIfAbsent(req.idempotencyKey(), k -> new AtomicInteger()).incrementAndGet();
        if (outageRemaining.getAndUpdate(n -> Math.max(0, n - 1)) > 0
                || attempt <= failFirstAttempts || ThreadLocalRandom.current().nextDouble() < failureRate) {
            throw new ArchiveException("Simulated archive outage (HTTP 503) on attempt " + attempt, true);
        }
        String ref = "ARC-" + UUID.randomUUID().toString().substring(0, 13).toUpperCase();
        try {
            Path dir = Files.createDirectories(root.resolve(ref));
            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("archiveReference", ref);
            manifest.put("idempotencyKey", req.idempotencyKey());
            manifest.put("caseNumber", req.caseNumber());
            manifest.put("receivedAt", Instant.now());
            manifest.put("metadata", req.metadata());
            manifest.put("documents", req.documents().stream().map(d -> Map.of(
                    "documentId", d.documentId(), "name", d.name(), "type", d.type(), "version", d.version(),
                    "file", d.documentId() + "_v" + d.version() + "_" + safe(d.filename()),
                    "contentType", d.contentType(), "sha256", d.sha256())).toList());
            for (ArchiveRequest.ArchiveDocument d : req.documents()) {
                Files.write(dir.resolve(d.documentId() + "_v" + d.version() + "_" + safe(d.filename())), d.content());
            }
            json.writeValue(dir.resolve("metadata.json").toFile(), manifest);
        } catch (IOException e) {
            throw new ArchiveException("Archive storage error: " + e.getMessage(), true);
        }
        referencesByKey.put(req.idempotencyKey(), ref);
        log.info("Archive: stored {} as {} in {}", req.caseNumber(), ref, root);
        return new ArchiveResponse(ref, Instant.now(), false);
    }

    /** Makes the next {@code attempts} submissions fail (used by tests and demos). */
    public void simulateOutage(int attempts) {
        outageRemaining.set(attempts);
    }

    private static String safe(String filename) {
        return filename == null ? "document" : filename.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    List<String> references() {
        return List.copyOf(referencesByKey.values());
    }
}
