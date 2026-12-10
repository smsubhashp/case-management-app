# Setup and Run Guide: Case Management Application

Spring Boot app with Spring Security login (users kept in a CSV file), a **jBPM BPMN process on Kogito** for the
workflow, and **Drools rules loaded at runtime from `.drl` files**. Edit the rules without rebuilding.

---

## 1. Prerequisites

| Tool | Version | Check with |
|---|---|---|
| JDK | **21 or newer** (tested with 23) | `java -version` |
| Apache Maven | **3.9+** | `mvn -v` |
| Internet access | first build only, to download dependencies from Maven Central (~300 MB) | |
| Free TCP port | **8090** by default (change with the `PORT` variable) | |
| Browser | any modern browser | |

Optional:
* **VS Code + "Apache KIE BPMN Editor"** extension, or <https://demo.bpmn.io>, to view or edit the BPMN diagram.
* Any text editor for the `.drl` rule files.

No separate database, jBPM server or Drools server is needed. Everything runs inside the Spring Boot app:
* an H2 file database in `data/`
* the Kogito process engine
* the Drools rule engine

### Installing the prerequisites on Windows

```powershell
winget install EclipseAdoptium.Temurin.21.JDK
```
```powershell
winget install Apache.Maven
```
Open a new terminal afterwards so `java` and `mvn` are on the `PATH`.

---

## 2. Build and run

All commands run from the `case-management-app` folder.

**1. Build and run the tests.** About 2–3 minutes the first time, while Maven downloads the dependencies.
```powershell
mvn clean verify
```
Expected result: `Tests run: 19, Failures: 0, Errors: 0` and `BUILD SUCCESS`.

**2. Start the application.**
```powershell
mvn spring-boot:run
```
Wait for `Started CaseManagementApplication`, then open **http://localhost:8090**.

**3. (Optional) Run as a jar.**
```powershell
mvn clean package -DskipTests
```
```powershell
java -jar target/case-management-app-1.0.0-SNAPSHOT.jar
```
> Start the jar **from the `case-management-app` folder** so it finds `./rules`, `./data` and `./data/users.csv`.
> You can also point to other folders, for example
> `java -jar app.jar --app.rules.dir=D:/rules --app.users.csv-path=D:/users.csv`.

**Use a different port:**
```powershell
$env:PORT=9090; mvn spring-boot:run
```

**Stop:** press `Ctrl+C` in the terminal.

**Docker / Kubernetes / Cloudflare:** see [DEPLOYMENT.md](DEPLOYMENT.md).

---

## 3. First login

On first start the app creates `data/users.csv` with these demo users. They all use the password `ChangeMe@123`,
set by `app.users.seed-password` in `src/main/resources/application.properties`.

| Username | Role | What they do |
|---|---|---|
| `sysadmin` | USER_ADMIN | Users screen (writes `users.csv`), Audit log, Rules → Reload |
| `admin1`, `admin2` | CASE_ADMIN | Create cases, prepare drafts, submit, correct returned cases |
| `approver1` | FIRST_APPROVER | First approval |
| `approver2` | SECOND_APPROVER | Final approval |

**Change these passwords** under *My account*, or as `sysadmin` under *Users*.

### Try the whole workflow (about 3 minutes)

1. Sign in as **admin1** and go to **New Case**. Fill in title, subject, category and priority, type a draft, then **Create case**.
2. Click **Submit to First Approver**. The case page shows *jBPM process … waiting in: First Approval*.
3. Sign out. Sign in as **approver1**, open the task from *My Work*, and click **Approve**. Try *Return* without a comment and see the rule block it.
4. Sign in as **approver2** and click **Final approve & archive**.
5. A few seconds later the case is **Archived / Closed**. The archive package is in `data/archive/<ARC-…>/`.

To see the **Drools routing decision**, create a case with category **Finance**: it is assigned to `approver1` automatically.

---

## 4. Where things live

```
case-management-app/
├── rules/                                   ← Drools rules, loaded at RUNTIME (edit freely)
│   ├── case-workflow.drl                    core BRD rules (who may do what, integrity checks)
│   └── routing-and-warnings.drl             example decisions: routing, warnings, extra checks
├── src/main/resources/com/example/caseapp/process/
│   └── case-approval.bpmn                   jBPM process (compiled at BUILD time by Kogito)
├── src/main/resources/application.properties all settings
├── data/                                    created at runtime
│   ├── users.csv                            users (bcrypt hashes)
│   ├── casedb.mv.db                         H2 database: cases, documents, audit, process instances, user tasks
│   └── archive/                             output of the simulated third-party archive
└── src/main/java/com/example/caseapp/
    ├── process/   ProcessGateway (start process, list/complete tasks), CaseProcessService (BPMN service tasks), ProcessRecovery
    ├── rules/     RuleRepository (loads and watches *.drl), CaseContext (the rule fact)
    ├── service/   WorkflowService (user actions: rules check, then complete task), CaseService, RuleEngineService
    ├── archive/   ArchivalService, ArchiveClient, SimulatedArchiveClient
    ├── user/      CSV user store and maintenance;  config/SecurityConfig: Spring Security
    └── web/       MVC controllers (Thymeleaf templates in src/main/resources/templates)
```

---

## 5. How a request flows

```
User clicks "Approve"
   │
   ▼
WorkflowService ──► Drools (rules/*.drl): is APPROVE allowed for this user, role and case?  ── no ──► error shown, audited
   │ yes
   ▼
Records decision + exact document versions + audit
   │
   ▼
Completes the user's jBPM task "First Approval" ──► BPMN gateway "First decision" ──► service task "Route to Final Approver"
                                                                                      (asks Drools ROUTE_FINAL_APPROVER,
                                                                                       sets status, notifies)
                                                                                    ──► user task "Final Approval" (group SECOND_APPROVER)
```

**BPMN process `caseApproval`.** These are the nodes from BRD Part 3 §5:

Create case folder → Prepare draft *(creator)* → Validate submission *(Drools)* → First Approval *(FIRST_APPROVER)* →
Final Approval *(SECOND_APPROVER)* → Lock approved versions → Archive documents → Archived / Closed.

Plus these paths:
* Return → back to Prepare draft
* Reject → end
* Cancel → end
* Archive failure → *Wait before retry* timer → retry → after `app.archive.max-attempts` attempts, *Resolve archival failure* task

Process instances and user tasks are stored in the database, so they survive a restart.

---

## 6. Changing the rules: just edit a `.drl` file

The app watches the `rules/` folder (`app.rules.dir`) every 3 seconds (`app.rules.reload-interval-ms`).

| You do | Result |
|---|---|
| **Add** a new `my-rules.drl` file | Compiled and active within ~3 s, on the next action |
| **Edit** an existing file | Recompiled within ~3 s |
| **Delete** a file | Its rules are removed within ~3 s |
| Save a file with a **syntax error** | The previous rules **stay active**. The error is shown on the **Rules** page and in the log |

You don't need to rebuild, restart or change any Java code. The **Rules** page (top menu) shows:
* the files and active rules
* the rule set version
* any compile errors
* a **Reload now** button, for `sysadmin`

### Template for a new rule file

```drl
package com.example.caseapp.rules.custom;      // any package name

import com.example.caseapp.rules.CaseContext;

rule "HR cases need a description"
when
    $c : CaseContext( action == "SUBMIT",
                      attributes["category"] == "HR",
                      attributes["description"] == null || attributes["description"] == "" )
then
    $c.block("HR cases must include a description.");
    $c.fired(drools.getRule().getName());     // optional: shows the rule name in the audit trail
end
```

### What a rule can read (the `CaseContext` fact)

| Field | Meaning |
|---|---|
| `action` | `SUBMIT`, `EDIT`, `CANCEL`, `APPROVE`, `RETURN`, `REJECT`, `RETRY_ARCHIVE` (user actions). Also `VALIDATE_SUBMISSION`, `ARCHIVE`, `COMPLETE_ARCHIVE`, `ROUTE_FIRST_APPROVER`, `ROUTE_FINAL_APPROVER` (asked by the BPMN process as user `system`) |
| `actorId`, `actorRoles` | Who is acting. Roles are `CASE_ADMIN`, `FIRST_APPROVER`, `SECOND_APPROVER`, `USER_ADMIN`, `SYSTEM` |
| `status` | Current case status, e.g. `DRAFT`, `PENDING_FIRST_APPROVAL` |
| `creatorId`, `assignedApproverId`, `firstApproverId` | Case creator, current named assignee, who gave first approval |
| `mandatoryMetadataComplete`, `requiredDocumentsPresent`, `commentPresent` | Validation flags |
| `locked`, `finalApprovalComplete`, `approvedVersionsMatchCurrent`, `archiveConfirmed` | Integrity flags |
| `attributes["…"]` | Case data: `title`, `category`, `priority`, `subjectParty`, `description`, `createdBy`, `submissionRound`, `documentCount`, `primaryDraftCount`, `supportingDocumentCount`, `totalSizeBytes`, `dueDate`, `daysUntilDue`, `namedFirstApprover`, `namedFinalApprover` |

To expose more case data to rules, add a key in `CaseContextFactory.attributes()`. That is the only Java change ever needed.

### What a rule can decide

| Call | Effect |
|---|---|
| `$c.allow("NEXT_STATUS")` / `$c.allow(null)` | Marks the action as legal |
| `$c.block("reason")` | Stops the action. The reason is shown to the user and audited. Block always wins over allow |
| `$c.warn("message")` | The action goes ahead, and the user sees a yellow warning |
| `$c.assignTo("username")` | Routing decision for `ROUTE_FIRST_APPROVER` / `ROUTE_FINAL_APPROVER` (used when the creator didn't pick an approver) |

**Default-deny:** a user action runs only if at least one rule called `allow` **and** no rule called `block`.
If you delete the allow rule for an action, nobody can perform it.

---

## 7. Changing the BPMN process

The process is compiled into Java by the `kogito-maven-plugin` **at build time**, so process changes need a rebuild.
Rule changes do not.

1. Open `src/main/resources/com/example/caseapp/process/case-approval.bpmn` in a BPMN editor
   (VS Code "Apache KIE BPMN Editor", or import it at <https://demo.bpmn.io>).
2. Change the flow. Service tasks call public methods of `CaseProcessService` by name. Each takes `Long caseId`
   and returns a value.
3. Rebuild and restart:
   ```powershell
   mvn clean spring-boot:run
   ```

Rules about the decision steps (validation, routing, permissions) belong in `rules/*.drl`, so most business changes
never touch the BPMN.

---

## 8. Managing users (CSV)

* In the app: sign in as `sysadmin` and open **Users**. You can add users, edit roles, enable or disable them, reset passwords and delete users.
* By hand: edit `data/users.csv`. The app re-reads it automatically. Format:
  ```
  username,password,full_name,email,roles,enabled
  jdoe,{bcrypt}$2a$10$....,Jane Doe,jdoe@example.com,FIRST_APPROVER|SECOND_APPROVER,true
  ```
  Passwords must be bcrypt hashes with the `{bcrypt}` prefix. The simplest way to get one is to create or reset the user in the app.

---

## 9. Useful settings (`application.properties`)

| Property | Default | Purpose |
|---|---|---|
| `server.port` / env `PORT` | 8090 | HTTP port |
| `app.rules.dir` | `./rules` | Folder with `*.drl` files |
| `app.rules.reload-interval-ms` | 3000 | How often the rules folder is checked |
| `app.users.csv-path` | `./data/users.csv` | User file |
| `app.users.seed-password` | `ChangeMe@123` | Password of demo users created on first start |
| `app.workflow.allow-self-approval` | false | Lets a creator approve their own case |
| `app.archive.max-attempts` | 4 | Archive attempts before escalation |
| `app.archive.retry-delay` | PT10S | BPMN retry timer (ISO-8601 duration) |
| `app.archive.simulated.fail-first-attempts` | 0 | Set to e.g. 5 to demo retries and escalation |
| `spring.datasource.url` | H2 file `./data/casedb` | Change to PostgreSQL for production |

---

## 10. Troubleshooting

| Problem | Fix |
|---|---|
| `Port 8090 already in use` | Run with another port: `$env:PORT=9090; mvn spring-boot:run` |
| Every action says "not authorised" | The Rules page shows "Attention needed" or no files. Make sure `rules/` contains `case-workflow.drl` and you started the app from the `case-management-app` folder |
| Rule change not picked up | Wait 3 s or press **Rules → Reload now**. Check the Rules page for compile errors |
| Build fails downloading `org.kie` / `org.jbpm` artifacts | Check internet or proxy access to Maven Central, then run `mvn -U clean verify` |
| `UnsupportedClassVersionError` | You are running Java older than 21. Install JDK 21+ |
| Start completely fresh | Stop the app, delete the `data/` folder, start again. Demo users are recreated |
| Case stuck in "Archival Failed" with no button | It is waiting on the retry timer, so wait `app.archive.retry-delay`. After the last attempt, the creator or final approver gets a **Retry archival now** button |

---

## 11. Known limits

* **Timers are in memory:** Kogito on Spring Boot has no persistent timer store, so BPMN timers live in memory.
  If the app restarts while a case waits on *Wait before retry*, `ProcessRecovery` re-triggers the archive step within about a minute.
* **One named approver only:** when a case has a named approver, the jBPM task stays a group task, and the Drools rule *"Block decision by someone other than the assigned approver"* plus the work queue limit it to that person.
* **Not production-ready yet:**
  * Use PostgreSQL. Kogito ships PostgreSQL scripts.
  * Serve over HTTPS.
  * Replace `SimulatedArchiveClient` with the real archive client.
