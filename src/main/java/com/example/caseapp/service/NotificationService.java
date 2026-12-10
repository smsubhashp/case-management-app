package com.example.caseapp.service;

import com.example.caseapp.domain.Notification;
import com.example.caseapp.repo.NotificationRepository;
import com.example.caseapp.user.CsvUserStore;
import com.example.caseapp.user.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** In-app notifications (FR-09). Replace/extend {@link #notify} to send e-mail as well. */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository repo;
    private final CsvUserStore users;

    public NotificationService(NotificationRepository repo, CsvUserStore users) {
        this.repo = repo;
        this.users = users;
    }

    @Transactional
    public void notify(String recipient, Long caseId, String message) {
        if (recipient == null || recipient.isBlank()) return;
        Notification n = new Notification();
        n.setRecipient(recipient);
        n.setCaseId(caseId);
        n.setMessage(message);
        n.setCreatedAt(Instant.now());
        repo.save(n);
        log.info("NOTIFY {} : {}", recipient, message);
    }

    @Transactional
    public void notifyAll(Collection<String> recipients, Long caseId, String message) {
        new LinkedHashSet<>(recipients).forEach(r -> notify(r, caseId, message));
    }

    /** Assigned user if set, otherwise every enabled user holding the role. */
    @Transactional
    public void notifyAssigneeOrRole(String assignee, Role role, Long caseId, String message) {
        if (assignee != null && !assignee.isBlank()) {
            notify(assignee, caseId, message);
        } else {
            Set<String> names = new LinkedHashSet<>();
            users.findByRole(role).forEach(u -> names.add(u.username()));
            notifyAll(names, caseId, message);
        }
    }

    @Transactional(readOnly = true)
    public List<Notification> latest(String username) {
        return repo.findTop20ByRecipientOrderByCreatedAtDesc(username);
    }

    @Transactional(readOnly = true)
    public long unread(String username) {
        return repo.countByRecipientAndReadFlagFalse(username);
    }

    @Transactional
    public void markAllRead(String username) {
        repo.markAllRead(username);
    }
}
