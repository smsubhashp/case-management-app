package com.example.caseapp;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.stream.Stream;

/** Copies the real ./rules folder to target/test-rules (app.rules.dir in tests) before the context starts. */
final class TestRules {

    static final Path DIR = Path.of("target/test-rules");

    private TestRules() {
    }

    static void prepare() {
        try {
            Files.createDirectories(DIR);
            try (Stream<Path> old = Files.list(DIR)) {
                for (Path p : old.toList()) Files.delete(p);
            }
            try (Stream<Path> src = Files.list(Path.of("rules"))) {
                for (Path p : src.filter(f -> f.toString().endsWith(".drl")).toList()) {
                    Files.copy(p, DIR.resolve(p.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
