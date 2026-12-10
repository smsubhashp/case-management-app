package com.example.caseapp.process;

import com.example.caseapp.domain.CaseFile;
import com.example.caseapp.security.CurrentUser;
import com.example.caseapp.service.WorkflowDeniedException;
import org.kie.kogito.Model;
import org.kie.kogito.auth.IdentityProvider;
import org.kie.kogito.auth.IdentityProviders;
import org.kie.kogito.internal.process.runtime.KogitoNodeInstance;
import org.kie.kogito.process.Process;
import org.kie.kogito.process.ProcessInstance;
import org.kie.kogito.usertask.UserTaskService;
import org.kie.kogito.usertask.view.UserTaskView;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Thin facade over the Kogito-generated {@code caseApproval} BPMN process and the jBPM user-task service.
 * User tasks are identified by their BPMN node id, which is also the task name:
 * {@value #PREPARE_DRAFT}, {@value #FIRST_APPROVAL}, {@value #FINAL_APPROVAL}, {@value #RESOLVE_ARCHIVAL}.
 */
@Component
public class ProcessGateway {

    public static final String PROCESS_ID = "caseApproval";
    public static final String PREPARE_DRAFT = "PrepareDraft";
    public static final String FIRST_APPROVAL = "FirstApproval";
    public static final String FINAL_APPROVAL = "FinalApproval";
    public static final String RESOLVE_ARCHIVAL = "ResolveArchival";

    private static final Map<String, String> TASK_LABELS = Map.of(
            PREPARE_DRAFT, "Prepare / correct draft",
            FIRST_APPROVAL, "First approval",
            FINAL_APPROVAL, "Final approval",
            RESOLVE_ARCHIVAL, "Resolve archival failure");

    /** An open user task as shown in work queues. */
    public record Task(String id, String name, String label, Long caseId, String processInstanceId, String state,
                       String owner) {
    }

    private static final Logger log = LoggerFactory.getLogger(ProcessGateway.class);

    private final Process<? extends Model> process;
    private final UserTaskService userTasks;
    private final String retryDelay;

    public ProcessGateway(@Qualifier(PROCESS_ID) Process<? extends Model> process, UserTaskService userTasks,
                          @Value("${app.archive.retry-delay:PT10S}") String retryDelay) {
        this.process = process;
        this.userTasks = userTasks;
        this.retryDelay = retryDelay;
    }

    /** Starts the process for a new case; returns the process instance id. */
    public String start(CaseFile c) {
        ProcessInstance<? extends Model> pi = process.createInstance(c.getCaseNumber(), model(c));
        pi.start();
        log.info("Started process {} for {}", pi.id(), c.getCaseNumber());
        return pi.id();
    }

    /** Starts a process directly at a node - used to attach existing cases to the workflow. */
    public String startFrom(CaseFile c, String nodeId) {
        ProcessInstance<? extends Model> pi = process.createInstance(c.getCaseNumber(), model(c));
        pi.startFrom(nodeId);
        log.info("Started process {} for {} at node {}", pi.id(), c.getCaseNumber(), nodeId);
        return pi.id();
    }

    public boolean isActive(String processInstanceId) {
        return processInstanceId != null && process.instances().findById(processInstanceId)
                .map(pi -> pi.status() == ProcessInstance.STATE_ACTIVE).orElse(false);
    }

    /** Names of the BPMN nodes the case is currently waiting in (e.g. "First Approval"). */
    public List<String> activeNodeNames(String processInstanceId) {
        if (processInstanceId == null) return List.of();
        return process.instances().findById(processInstanceId)
                .map(pi -> pi.findNodes(n -> true).stream().map(KogitoNodeInstance::getNodeName).distinct().toList())
                .orElse(List.of());
    }

    /** Active node instances (id, definition id) - used by recovery. */
    public Optional<ProcessInstance<? extends Model>> instance(String processInstanceId) {
        return processInstanceId == null ? Optional.empty() : process.instances().findById(processInstanceId)
                .map(pi -> (ProcessInstance<? extends Model>) pi);
    }

    public List<ProcessInstance<? extends Model>> activeInstances() {
        List<ProcessInstance<? extends Model>> list = new ArrayList<>();
        process.instances().stream().filter(pi -> pi.status() == ProcessInstance.STATE_ACTIVE).forEach(list::add);
        return list;
    }

    /** Open tasks the user may work on (jBPM checks actor/group/excluded users). */
    public List<Task> tasksFor(CurrentUser user) {
        return userTasks.list(identity(user)).stream()
                .filter(t -> t.getStatus() != null && t.getStatus().getTerminate() == null && t.getTaskName() != null)
                .map(ProcessGateway::toTask)
                .toList();
    }

    public Optional<Task> taskFor(CaseFile c, String taskName, CurrentUser user) {
        if (c.getProcessInstanceId() == null) return Optional.empty();
        return tasksFor(user).stream()
                .filter(t -> taskName.equals(t.name()) && c.getProcessInstanceId().equals(t.processInstanceId()))
                .findFirst();
    }

    /** Claims (if needed) and completes the task with the given decision; the process continues synchronously. */
    public void complete(CaseFile c, String taskName, CurrentUser user, String decision) {
        Task task = taskFor(c, taskName, user).orElseThrow(() -> new WorkflowDeniedException(decision,
                List.of("There is no open '" + TASK_LABELS.getOrDefault(taskName, taskName) + "' task for you on "
                        + c.getCaseNumber() + ".")));
        IdentityProvider id = identity(user);
        if ("Ready".equals(task.state())) {
            userTasks.transition(task.id(), "claim", Map.of(), id);
        }
        userTasks.transition(task.id(), "complete", Map.of("decision", decision), id)
                .orElseThrow(() -> new WorkflowDeniedException(decision, List.of("The task could not be completed.")));
    }

    public static String label(String taskName) {
        return taskName == null ? "" : TASK_LABELS.getOrDefault(taskName, taskName);
    }

    private Model model(CaseFile c) {
        Model m = process.createModel();
        Map<String, Object> vars = new HashMap<>();
        vars.put("caseId", c.getId());
        vars.put("creator", c.getCreatedBy());
        vars.put("retryDelay", retryDelay);
        m.fromMap(vars);
        return m;
    }

    private static IdentityProvider identity(CurrentUser user) {
        return IdentityProviders.of(user.username(), user.roles());
    }

    private static Task toTask(UserTaskView v) {
        Object caseId = v.getInputs() == null ? null : v.getInputs().get("caseId");
        Long id = caseId instanceof Number n ? n.longValue() : caseId == null ? null : Long.valueOf(caseId.toString());
        return new Task(v.getId(), v.getTaskName(), label(v.getTaskName()), id,
                v.getProcessInfo() == null ? null : v.getProcessInfo().getProcessInstanceId(),
                v.getStatus() == null ? null : v.getStatus().getName(), v.getActualOwner());
    }
}
