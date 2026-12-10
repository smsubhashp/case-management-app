package com.example.caseapp;

import com.example.caseapp.rules.CaseContext;
import com.example.caseapp.service.RuleEngineService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Exercises the DRL files from the rules folder through the runtime Drools engine. */
@SpringBootTest
class CaseRulesTest {

    static {
        TestRules.prepare();
    }

    @Autowired
    RuleEngineService rules;

    private CaseContext ctx(String action, String status, String actor, String role) {
        CaseContext c = new CaseContext();
        c.setAction(action);
        c.setStatus(status);
        c.setActorId(actor);
        c.setActorRoles(Set.of(role));
        c.setCreatorId("admin1");
        c.setCaseNumber("CASE-T");
        c.setMandatoryMetadataComplete(true);
        c.setRequiredDocumentsPresent(true);
        c.getAttributes().put("supportingDocumentCount", 0);
        return c;
    }

    @Test
    void creatorCanSubmitCompleteDraft() {
        CaseContext c = rules.evaluate(ctx("SUBMIT", "DRAFT", "admin1", "CASE_ADMIN"));
        assertThat(c.isPermitted()).isTrue();
        assertThat(c.getNextStatus()).isEqualTo("PENDING_FIRST_APPROVAL");
    }

    @Test
    void incompleteCaseCannotBeSubmitted() {
        CaseContext in = ctx("SUBMIT", "DRAFT", "admin1", "CASE_ADMIN");
        in.setMandatoryMetadataComplete(false);
        in.setRequiredDocumentsPresent(false);
        CaseContext c = rules.evaluate(in);
        assertThat(c.isPermitted()).isFalse();
        assertThat(c.getReasons()).hasSize(2);
    }

    @Test
    void secondApproverCannotBypassFirstApproval() {
        assertThat(rules.evaluate(ctx("APPROVE", "PENDING_FIRST_APPROVAL", "approver2", "SECOND_APPROVER")).isPermitted()).isFalse();
    }

    @Test
    void creatorCannotApproveOwnCase() {
        CaseContext c = rules.evaluate(ctx("APPROVE", "PENDING_FIRST_APPROVAL", "admin1", "FIRST_APPROVER"));
        assertThat(c.isPermitted()).isFalse();
        assertThat(c.getReasons()).anyMatch(r -> r.contains("cannot approve their own case"));
    }

    @Test
    void returnRequiresComment() {
        assertThat(rules.evaluate(ctx("RETURN", "PENDING_FIRST_APPROVAL", "approver1", "FIRST_APPROVER")).isPermitted()).isFalse();
        CaseContext withComment = ctx("RETURN", "PENDING_FIRST_APPROVAL", "approver1", "FIRST_APPROVER");
        withComment.setCommentPresent(true);
        assertThat(rules.evaluate(withComment).getNextStatus()).isEqualTo("RETURNED_FOR_CHANGES");
    }

    @Test
    void finalApprovalBlockedWhenVersionsChanged() {
        CaseContext in = ctx("APPROVE", "PENDING_FINAL_APPROVAL", "approver2", "SECOND_APPROVER");
        in.setApprovedVersionsMatchCurrent(false);
        assertThat(rules.evaluate(in).isPermitted()).isFalse();
    }

    @Test
    void archivalRequiresFinalApproval() {
        CaseContext in = ctx("ARCHIVE", "APPROVED_PENDING_ARCHIVAL", "system", "SYSTEM");
        in.setFinalApprovalComplete(false);
        assertThat(rules.evaluate(in).isPermitted()).isFalse();
    }

    @Test
    void unknownActionIsDeniedByDefault() {
        CaseContext c = rules.evaluate(ctx("DELETE_EVERYTHING", "DRAFT", "admin1", "CASE_ADMIN"));
        assertThat(c.isPermitted()).isFalse();
        assertThat(c.getReasons()).isNotEmpty();
    }

    @Test
    void routingRuleAssignsFinanceCasesAndAttributesWork() {
        CaseContext in = ctx("ROUTE_FIRST_APPROVER", "PENDING_FIRST_APPROVAL", "system", "SYSTEM");
        in.getAttributes().put("category", "Finance");
        assertThat(rules.evaluate(in).getRecommendedAssignee()).isEqualTo("approver1");
    }

    @Test
    void criticalCaseWithoutEvidenceIsBlockedAndDueSoonWarns() {
        CaseContext in = ctx("SUBMIT", "DRAFT", "admin1", "CASE_ADMIN");
        in.getAttributes().put("priority", "Critical");
        in.getAttributes().put("daysUntilDue", 1);
        CaseContext c = rules.evaluate(in);
        assertThat(c.isPermitted()).isFalse();
        assertThat(c.getWarnings()).anyMatch(w -> w.contains("Due in 1 day"));
    }
}
