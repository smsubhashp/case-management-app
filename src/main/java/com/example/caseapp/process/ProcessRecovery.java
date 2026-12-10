package com.example.caseapp.process;

import com.example.caseapp.audit.AuditService;
import com.example.caseapp.config.ClusterLock;
import com.example.caseapp.domain.ArchiveRecord;
import com.example.caseapp.domain.CaseFile;
import com.example.caseapp.repo.ArchiveRecordRepository;
import com.example.caseapp.repo.CaseFileRepository;
import org.kie.kogito.Model;
import org.kie.kogito.internal.process.runtime.KogitoNodeInstance;
import org.kie.kogito.process.ProcessInstance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * Keeps cases and process instances consistent:
 * <ol>
 *   <li>On startup, any open case without an active process instance (e.g. created before jBPM was added)
 *       gets one started directly at the BPMN node matching its status.</li>
 *   <li>Every minute, archive timers that should have fired long ago are re-triggered. Kogito on Spring Boot
 *       keeps timers in memory, so a restart while a case waits on "Wait before retry" would otherwise
 *       leave it stuck. Process instances and user tasks themselves are persisted in the database.</li>
 * </ol>
 */
@Component
public class ProcessRecovery {

    private static final Logger log = LoggerFactory.getLogger(ProcessRecovery.class);
    private static final Set<String> TIMER_NODES = Set.of("Wait before retry", "Hand over to archive");
    private static final Duration GRACE = Duration.ofSeconds(60);

    private static final Map<String, String> NODE_FOR_STATUS = Map.of(
            "DRAFT", ProcessGateway.PREPARE_DRAFT,
            "RETURNED_FOR_CHANGES", ProcessGateway.PREPARE_DRAFT,
            "PENDING_FIRST_APPROVAL", ProcessGateway.FIRST_APPROVAL,
            "PENDING_FINAL_APPROVAL", ProcessGateway.FINAL_APPROVAL,
            "APPROVED_PENDING_ARCHIVAL", "MergeArchive",
            "ARCHIVAL_FAILED", "MergeArchive");

    private final CaseFileRepository cases;
    private final ArchiveRecordRepository archives;
    private final ProcessGateway process;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final ClusterLock lock;

    public ProcessRecovery(CaseFileRepository cases, ArchiveRecordRepository archives, ProcessGateway process,
                           AuditService audit, TransactionTemplate tx, ClusterLock lock) {
        this.cases = cases;
        this.archives = archives;
        this.process = process;
        this.audit = audit;
        // each case is attached in its own transaction, independent of the cluster-lock transaction
        this.tx = new TransactionTemplate(tx.getTransactionManager());
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.lock = lock;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void attachOrphanCases() {
        lock.runExclusively("process-attach", this::doAttach);   // one pod only when scaled out
    }

    private void doAttach() {
        for (CaseFile c : cases.findAll()) {
            if (c.getStatus().isTerminal() || process.isActive(c.getProcessInstanceId())) continue;
            String node = NODE_FOR_STATUS.get(c.getStatus().name());
            if (node == null) continue;
            try {
                tx.executeWithoutResult(s -> {
                    CaseFile fresh = cases.findById(c.getId()).orElseThrow();
                    String pid = process.startFrom(fresh, node);
                    fresh.setProcessInstanceId(pid);
                    audit.record(fresh.getId(), "workflow", "PROCESS_ATTACHED",
                            "Case had no active process; started BPMN process " + pid + " at node " + node);
                });
            } catch (Exception e) {
                log.error("Could not attach process to {}: {}", c.getCaseNumber(), e.getMessage(), e);
            }
        }
    }

    @Scheduled(fixedDelayString = "${app.process.timer-recovery-ms:60000}", initialDelay = 30000)
    public void recoverLostTimers() {
        lock.runExclusively("timer-recovery", this::doRecoverTimers);
    }

    private void doRecoverTimers() {
        for (ProcessInstance<? extends Model> pi : process.activeInstances()) {
            for (KogitoNodeInstance ni : pi.findNodes(n -> TIMER_NODES.contains(n.getNodeName()))) {
                Long caseId = caseId(pi);
                if (caseId == null || !overdue(caseId)) continue;
                try {
                    pi.cancelNodeInstance(ni.getStringId());
                    pi.triggerNode("MergeArchive");
                    audit.recordIndependent(caseId, "workflow", "TIMER_RECOVERED",
                            "Timer '" + ni.getNodeName() + "' was overdue (likely lost on restart); archival re-triggered");
                    log.warn("Recovered lost timer '{}' for case {}", ni.getNodeName(), caseId);
                } catch (Exception e) {
                    log.error("Timer recovery failed for process {}: {}", pi.id(), e.getMessage());
                }
            }
        }
    }

    private boolean overdue(Long caseId) {
        Instant limit = Instant.now().minus(GRACE);
        return archives.findByCaseIdOrderByIdDesc(caseId).stream().findFirst()
                .map(r -> r.getStatus() == ArchiveRecord.Status.RETRY_SCHEDULED && r.getNextAttemptAt() != null
                        && r.getNextAttemptAt().isBefore(limit))
                .orElseGet(() -> cases.findById(caseId).map(c -> c.getUpdatedAt() != null && c.getUpdatedAt().isBefore(limit))
                        .orElse(false));
    }

    private static Long caseId(ProcessInstance<? extends Model> pi) {
        Object v = pi.variables().toMap().get("caseId");
        return v instanceof Number n ? n.longValue() : null;
    }
}
