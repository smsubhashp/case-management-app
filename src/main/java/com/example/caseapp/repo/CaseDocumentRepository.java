package com.example.caseapp.repo;

import com.example.caseapp.domain.CaseDocument;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CaseDocumentRepository extends JpaRepository<CaseDocument, Long> {
}
