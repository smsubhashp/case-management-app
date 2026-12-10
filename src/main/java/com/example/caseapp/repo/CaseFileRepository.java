package com.example.caseapp.repo;

import com.example.caseapp.domain.CaseFile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

public interface CaseFileRepository extends JpaRepository<CaseFile, Long>, JpaSpecificationExecutor<CaseFile> {

    @Query("select coalesce(max(c.id), 0) from CaseFile c")
    long maxId();
}
