# Case Management Application

Implementation of *Case Management BRD – jBPM + Drools*. It is a role-based, folder-based case workflow:

**Administrator drafts → First Approver → Second (Final) Approver → third-party archive → case closed**

| Concern | Technology |
|---|---|
| Web / MVC / UI | Spring Boot 3.5, Spring MVC, Thymeleaf |
| Login and authorisation | Spring Security (form login, BCrypt, role-based URLs and `@PreAuthorize`) |
| Users | **CSV file** `data/users.csv`, maintained from the UI or edited by hand |
| Workflow | **jBPM BPMN process on Kogito 10.2** (`case-approval.bpmn`): user tasks, gateways, timers; instances and tasks persisted in the DB |
| Business rules | **Drools** `rules/*.drl` compiled at runtime and **hot-reloaded** when a file is added or changed |
| Persistence | Spring Data JPA, H2 file DB (`data/casedb`) |
| Archival | `ArchiveClient` port with idempotency, retries, back-off and escalation; simulated archive writes to `data/archive/` |

## Run

**See [SETUP_README.md](SETUP_README.md) for prerequisites, step-by-step execution and how to write rules.**
**See [DEPLOYMENT.md](DEPLOYMENT.md) for Docker, Kubernetes autoscaling (1-3 pods) and Cloudflare exposure.**

Requires JDK 21+ and Maven 3.9+.

```powershell
mvn spring-boot:run
```

Open <http://localhost:8090> (set the `PORT` environment variable to change it).

On first start the app creates `data/users.csv` with demo users. They all use the password from
`app.users.seed-password` in `application.properties` (default `ChangeMe@123`). **Change these passwords** in *Users* or *My account*.

| Username | Role |
|---|---|
| `sysadmin` | USER_ADMIN: user maintenance, global audit log |
| `admin1`, `admin2` | CASE_ADMIN: Administrator / Case Creator |
| `approver1` | FIRST_APPROVER |
| `approver2` | SECOND_APPROVER: Final Approver |

Tests: `mvn test` runs 19 tests: rules, hot reload, and end-to-end process flows including archive retry and escalation.

## Users CSV

```
username,password,full_name,email,roles,enabled
admin1,{bcrypt}$2a$10$...,Asha Admin,admin1@example.com,CASE_ADMIN,true
```

* `password` is a Spring Security encoded hash (`{bcrypt}…`). Never put plain text here.
* `roles` is a `|`-separated list of `CASE_ADMIN`, `FIRST_APPROVER`, `SECOND_APPROVER`, `USER_ADMIN`.
* The file is written atomically by the app and **re-read automatically** when you edit it outside the app.

## How BPMN and Drools work together

* **jBPM (`case-approval.bpmn`)** owns the flow: the *Prepare draft*, *First Approval*, *Final Approval* and
  *Resolve archival failure* user tasks, the decision gateways, the *Wait before retry* timer, and every status change.
  It does this through service tasks implemented in `CaseProcessService`.
* **Drools (`rules/*.drl`)** owns the decisions:
  * who may do what (default-deny)
  * the BRD business rules
  * the BPMN *Validate submission* step
  * approver routing (`assignTo`)
  * warnings
* A user action is first checked by Drools, then recorded, then handed to the process by completing the user's task.
  The UI shows a button only when **both** an open task exists **and** the rules allow it.

## BRD coverage

| BRD | Where |
|---|---|
| FR-01/02 authentication, RBAC | `SecurityConfig`, `CsvUserDetailsService`, Drools rules, `CaseService.canView` |
| FR-03/04 case ID and folder | `CaseService.create`: `CASE-<year>-<seq>`, folder `/cases/<year>/<id>` |
| FR-05 documents and versions | `CaseDocument` / `DocumentVersion` (immutable, SHA-256), text editor or upload |
| FR-06/07 routing and decisions | BPMN gateways + Drools; named approver, Drools `assignTo` routing, or role group queue |
| FR-08 work queues | Dashboard built from jBPM user tasks |
| FR-09 notifications | `NotificationService` (in-app; add e-mail there) |
| FR-10 audit | `AuditService`: append-only, per case and global (`/admin/audit`) |
| FR-11 integrity | Approvals store reviewed versions; final approval locks; changed versions block approval or archival |
| FR-12/13 archival, retry, no duplicates | BPMN archive loop (retry timer, escalation user task) + `ArchivalService` with a unique idempotency key |
| FR-14 search | `/cases` filters: ID/title/subject, status, owner, approver, dates, archival |
| FR-15 admin config | User maintenance UI, `application.properties` (`app.*`) |

Policy choices for the BRD's open questions are configurable or easy to change in the DRL:
approvers only comment/decide (no editing), a resubmission restarts at the First Approver (new round),
self-approval is off (`app.workflow.allow-self-approval`), and one user may hold several roles but separation-of-duties rules still apply.

## Trying the failure path

Set `app.archive.simulated.fail-first-attempts=5` and restart. After final approval the case goes to *Archival Failed*.
The BPMN process waits on *Wait before retry* and tries again. After `app.archive.max-attempts` it opens the
*Resolve archival failure* task for the creator and final approvers, who see **Retry archival now**.
Retries reuse the same idempotency key, so the archive never stores a duplicate.

## Production notes

* Replace `SimulatedArchiveClient` with a real client (HTTP/SOAP/CMIS/OpenText) implementing `ArchiveClient`.
* Switch H2 to PostgreSQL (Kogito ships PostgreSQL scripts for process and user-task tables).
* Serve over HTTPS. Consider an identity provider (LDAP/OIDC) instead of the CSV if users grow beyond a small team.
