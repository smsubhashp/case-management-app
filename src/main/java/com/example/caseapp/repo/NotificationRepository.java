package com.example.caseapp.repo;

import com.example.caseapp.domain.Notification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    List<Notification> findTop20ByRecipientOrderByCreatedAtDesc(String recipient);

    long countByRecipientAndReadFlagFalse(String recipient);

    @Modifying
    @Query("update Notification n set n.readFlag = true where n.recipient = :recipient and n.readFlag = false")
    int markAllRead(@Param("recipient") String recipient);
}
