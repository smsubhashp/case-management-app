package com.example.caseapp.web;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Formatting helpers for templates: ${@fmt.dt(instant)}. */
@Component("fmt")
public class Fmt {

    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm").withZone(ZoneId.systemDefault());

    public String dt(Instant i) {
        return i == null ? "—" : DT.format(i);
    }

    public String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.1f MB", bytes / (1024.0 * 1024));
    }

    public String shortHash(String h) {
        return h == null || h.length() < 12 ? h : h.substring(0, 12) + "…";
    }
}
