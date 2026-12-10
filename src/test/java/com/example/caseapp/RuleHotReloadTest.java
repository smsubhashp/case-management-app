package com.example.caseapp;

import com.example.caseapp.rules.CaseContext;
import com.example.caseapp.rules.RuleRepository;
import com.example.caseapp.service.RuleEngineService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Adding / editing / breaking a DRL file in the rules folder takes effect without restart. */
@SpringBootTest
class RuleHotReloadTest {

    static {
        TestRules.prepare();
    }

    static final Path EXTRA = TestRules.DIR.resolve("extra-test.drl");

    @Autowired RuleRepository repository;
    @Autowired RuleEngineService rules;

    private CaseContext submitHr() {
        CaseContext c = new CaseContext();
        c.setAction("SUBMIT");
        c.setStatus("DRAFT");
        c.setActorId("admin1");
        c.setCreatorId("admin1");
        c.setActorRoles(Set.of("CASE_ADMIN"));
        c.setMandatoryMetadataComplete(true);
        c.setRequiredDocumentsPresent(true);
        c.getAttributes().put("category", "HR");
        c.getAttributes().put("supportingDocumentCount", 1);
        return c;
    }

    @AfterEach
    void cleanup() throws Exception {
        Files.deleteIfExists(EXTRA);
        repository.watch();
    }

    @Test
    void newDrlFileIsPickedUpEditedAndBrokenFilesKeepPreviousRules() throws Exception {
        assertThat(rules.evaluate(submitHr()).isPermitted()).isTrue();

        // 1. drop in a new rule file -> active on the next poll
        Files.writeString(EXTRA, """
                package com.example.caseapp.rules.extra;
                import com.example.caseapp.rules.CaseContext;
                rule "HR needs description"
                when $c : CaseContext( action == "SUBMIT", attributes["category"] == "HR", attributes["description"] == null )
                then $c.block("HR cases must include a description."); end
                """);
        repository.watch();
        assertThat(repository.status().ruleNames()).contains("HR needs description");
        assertThat(rules.evaluate(submitHr()).getReasons()).contains("HR cases must include a description.");

        // 2. break the file -> error reported, previous rules (including the HR rule) stay active
        Thread.sleep(20);
        Files.writeString(EXTRA, "package broken; rule \"oops\" when $c : NoSuchFact( ) then end");
        repository.watch();
        assertThat(repository.status().errors()).isNotEmpty();
        assertThat(rules.evaluate(submitHr()).getReasons()).contains("HR cases must include a description.");

        // 3. remove the file -> back to the original rule set
        Files.delete(EXTRA);
        repository.watch();
        assertThat(repository.status().errors()).isEmpty();
        assertThat(rules.evaluate(submitHr()).isPermitted()).isTrue();
    }
}
