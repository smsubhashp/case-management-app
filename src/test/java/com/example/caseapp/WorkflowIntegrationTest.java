package com.example.caseapp;

import com.example.caseapp.archive.SimulatedArchiveClient;
import com.example.caseapp.domain.CaseFile;
import com.example.caseapp.domain.CaseStatus;
import com.example.caseapp.domain.DocumentType;
import com.example.caseapp.process.ProcessGateway;
import com.example.caseapp.repo.ArchiveRecordRepository;
import com.example.caseapp.repo.CaseFileRepository;
import com.example.caseapp.security.CurrentUser;
import com.example.caseapp.service.CaseService;
import com.example.caseapp.service.WorkflowDeniedException;
import com.example.caseapp.service.WorkflowService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** BRD acceptance criteria end-to-end: UI services -> Drools -> jBPM process -> archival. */
@SpringBootTest
class WorkflowIntegrationTest {

    static {
        TestRules.prepare();
    }

    static final CurrentUser ADMIN = new CurrentUser("admin1", Set.of("CASE_ADMIN"));
    static final CurrentUser FIRST = new CurrentUser("approver1", Set.of("FIRST_APPROVER"));
    static final CurrentUser SECOND = new CurrentUser("approver2", Set.of("SECOND_APPROVER"));

    @Autowired CaseService cases;
    @Autowired WorkflowService workflow;
    @Autowired CaseFileRepository repo;
    @Autowired ArchiveRecordRepository archiveRecords;
    @Autowired ProcessGateway process;
    @Autowired SimulatedArchiveClient archive;

    private Long newCase(boolean withDraft, String category) {
        CaseFile c = cases.create(new CaseService.CaseForm("Supplier contract", "desc", category, "High",
                "ACME Ltd", null, null, null), ADMIN);
        if (withDraft) {
            cases.addDocument(c.getId(), "Contract", DocumentType.PRIMARY_DRAFT, text("draft v1"), null, ADMIN);
        }
        return c.getId();
    }

    private static CaseService.NewContent text(String s) {
        return new CaseService.NewContent("contract.md", "text/markdown", s.getBytes(StandardCharsets.UTF_8));
    }

    private CaseStatus status(Long id) {
        return repo.findById(id).orElseThrow().getStatus();
    }

    private boolean hasTask(CurrentUser user, Long caseId, String task) {
        return process.tasksFor(user).stream().anyMatch(t -> caseId.equals(t.caseId()) && task.equals(t.name()));
    }

    @Test
    void happyPathRunsThroughBpmnAndEndsArchived() {
        Long id = newCase(true, "Legal");
        assertThat(repo.findById(id).orElseThrow().getProcessInstanceId()).isNotNull();
        assertThat(hasTask(ADMIN, id, ProcessGateway.PREPARE_DRAFT)).isTrue();

        workflow.submit(id, ADMIN);
        assertThat(status(id)).isEqualTo(CaseStatus.PENDING_FIRST_APPROVAL);
        assertThat(hasTask(FIRST, id, ProcessGateway.FIRST_APPROVAL)).isTrue();
        assertThat(hasTask(ADMIN, id, ProcessGateway.FIRST_APPROVAL)).isFalse();

        workflow.approve(id, "looks good", FIRST);
        assertThat(status(id)).isEqualTo(CaseStatus.PENDING_FINAL_APPROVAL);
        assertThat(hasTask(SECOND, id, ProcessGateway.FINAL_APPROVAL)).isTrue();

        workflow.approve(id, null, SECOND);
        await().atMost(Duration.ofSeconds(15)).until(() -> status(id) == CaseStatus.ARCHIVED_CLOSED);

        CaseFile c = repo.findById(id).orElseThrow();
        assertThat(c.isLocked()).isTrue();
        assertThat(c.getArchiveReference()).startsWith("ARC-");
        assertThat(archiveRecords.findByCaseIdOrderByIdDesc(id)).hasSize(1);
        assertThat(process.isActive(c.getProcessInstanceId())).isFalse();
    }

    @Test
    void cannotSubmitWithoutPrimaryDraft() {
        Long id = newCase(false, "Legal");
        assertThatThrownBy(() -> workflow.submit(id, ADMIN)).isInstanceOf(WorkflowDeniedException.class);
        assertThat(status(id)).isEqualTo(CaseStatus.DRAFT);
        assertThat(hasTask(ADMIN, id, ProcessGateway.PREPARE_DRAFT)).isTrue();
    }

    @Test
    void returnEditResubmitLoopsBackInTheProcess() {
        Long id = newCase(true, "Legal");
        workflow.submit(id, ADMIN);
        assertThatThrownBy(() -> workflow.returnForChanges(id, " ", FIRST)).isInstanceOf(WorkflowDeniedException.class);
        workflow.returnForChanges(id, "Fix clause 4", FIRST);
        assertThat(status(id)).isEqualTo(CaseStatus.RETURNED_FOR_CHANGES);
        assertThat(hasTask(ADMIN, id, ProcessGateway.PREPARE_DRAFT)).isTrue();

        Long docId = cases.view(id, ADMIN).getDocuments().get(0).getId();
        cases.addVersion(id, docId, text("draft v2"), "clause 4 fixed", ADMIN);
        workflow.submit(id, ADMIN);

        CaseFile c = cases.view(id, ADMIN);
        assertThat(c.getStatus()).isEqualTo(CaseStatus.PENDING_FIRST_APPROVAL);
        assertThat(c.getSubmissionRound()).isEqualTo(2);
        assertThat(c.getDocuments().get(0).getVersions()).hasSize(2);
    }

    @Test
    void approverCannotEditAndSecondCannotSkipFirst() {
        Long id = newCase(true, "Legal");
        workflow.submit(id, ADMIN);
        assertThatThrownBy(() -> workflow.approve(id, null, SECOND)).isInstanceOf(WorkflowDeniedException.class);
        assertThatThrownBy(() -> cases.addVersion(id, cases.view(id, ADMIN).getDocuments().get(0).getId(),
                text("sneaky"), null, FIRST)).isInstanceOf(WorkflowDeniedException.class);
    }

    @Test
    void firstApproverCannotAlsoGiveFinalApproval() {
        CurrentUser both = new CurrentUser("approver9", Set.of("FIRST_APPROVER", "SECOND_APPROVER"));
        Long id = newCase(true, "Legal");
        workflow.submit(id, ADMIN);
        workflow.approve(id, null, both);
        assertThatThrownBy(() -> workflow.approve(id, null, both)).isInstanceOf(WorkflowDeniedException.class);
    }

    @Test
    void rejectEndsTheProcess() {
        Long id = newCase(true, "Legal");
        workflow.submit(id, ADMIN);
        workflow.reject(id, "Out of policy", FIRST);
        assertThat(status(id)).isEqualTo(CaseStatus.REJECTED);
        assertThat(process.isActive(repo.findById(id).orElseThrow().getProcessInstanceId())).isFalse();
    }

    @Test
    void droolsRoutingDecisionAssignsFinanceCaseToApprover1() {
        CurrentUser otherFirst = new CurrentUser("approver7", Set.of("FIRST_APPROVER"));
        Long id = newCase(true, "Finance");
        workflow.submit(id, ADMIN);
        assertThat(repo.findById(id).orElseThrow().getCurrentAssignee()).isEqualTo("approver1");
        assertThat(cases.workQueue(otherFirst)).noneMatch(q -> q.caseFile().getId().equals(id));
        assertThat(cases.workQueue(FIRST)).anyMatch(q -> q.caseFile().getId().equals(id));
        assertThatThrownBy(() -> workflow.approve(id, null, otherFirst)).isInstanceOf(WorkflowDeniedException.class);
    }

    @Test
    void archiveOutageRetriesThenEscalatesThenManualRetrySucceedsWithoutDuplicates() {
        Long id = newCase(true, "Legal");
        workflow.submit(id, ADMIN);
        workflow.approve(id, null, FIRST);
        archive.simulateOutage(2);                  // max-attempts=2 in tests -> RETRY, then ESCALATE
        workflow.approve(id, null, SECOND);

        await().atMost(Duration.ofSeconds(15)).until(() -> hasTask(ADMIN, id, ProcessGateway.RESOLVE_ARCHIVAL));
        assertThat(status(id)).isEqualTo(CaseStatus.ARCHIVAL_FAILED);

        workflow.retryArchive(id, ADMIN);
        await().atMost(Duration.ofSeconds(15)).until(() -> status(id) == CaseStatus.ARCHIVED_CLOSED);
        assertThat(archiveRecords.findByCaseIdOrderByIdDesc(id)).hasSize(1);
        assertThat(archiveRecords.findByCaseIdOrderByIdDesc(id).get(0).getExternalReference()).startsWith("ARC-");
    }
}
