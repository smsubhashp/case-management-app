package com.example.caseapp.web;

import com.example.caseapp.archive.ArchivalService;
import com.example.caseapp.audit.AuditService;
import com.example.caseapp.domain.CaseFile;
import com.example.caseapp.domain.CaseStatus;
import com.example.caseapp.domain.DocumentType;
import com.example.caseapp.domain.DocumentVersion;
import com.example.caseapp.security.CurrentUser;
import com.example.caseapp.service.CaseService;
import com.example.caseapp.service.WorkflowService;
import com.example.caseapp.user.CsvUserStore;
import com.example.caseapp.user.Role;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

@Controller
@RequestMapping("/cases")
public class CaseController {

    static final List<String> CATEGORIES = List.of("Legal", "Compliance", "Finance", "HR", "Customer", "Operations");
    static final List<String> PRIORITIES = List.of("Low", "Medium", "High", "Critical");

    private final CaseService cases;
    private final WorkflowService workflow;
    private final ArchivalService archival;
    private final AuditService audit;
    private final CsvUserStore users;

    public CaseController(CaseService cases, WorkflowService workflow, ArchivalService archival,
                          AuditService audit, CsvUserStore users) {
        this.cases = cases;
        this.workflow = workflow;
        this.archival = archival;
        this.audit = audit;
        this.users = users;
    }

    // ------------------------------------------------------------ list / search (FR-14)

    @GetMapping
    public String list(@RequestParam(required = false) String q,
                       @RequestParam(required = false) CaseStatus status,
                       @RequestParam(required = false) String owner,
                       @RequestParam(required = false) String approver,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                       @RequestParam(required = false) Boolean archived,
                       Model model) {
        model.addAttribute("cases", cases.search(new CaseService.SearchCriteria(q, status, owner, approver, from, to, archived),
                CurrentUser.get()));
        model.addAttribute("statuses", CaseStatus.values());
        model.addAttribute("q", q);
        model.addAttribute("status", status);
        model.addAttribute("owner", owner);
        model.addAttribute("approver", approver);
        model.addAttribute("from", from);
        model.addAttribute("to", to);
        model.addAttribute("archived", archived);
        return "cases/list";
    }

    // ------------------------------------------------------------ create

    @GetMapping("/new")
    public String newForm(Model model) {
        formModel(model);
        return "cases/new";
    }

    @PostMapping
    public String create(@RequestParam String title, @RequestParam(required = false) String description,
                         @RequestParam(required = false) String category, @RequestParam(required = false) String priority,
                         @RequestParam(required = false) String subjectParty,
                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueDate,
                         @RequestParam(required = false) String firstApprover,
                         @RequestParam(required = false) String secondApprover,
                         @RequestParam(required = false) MultipartFile draftFile,
                         @RequestParam(required = false) String draftText,
                         RedirectAttributes ra) throws IOException {
        CurrentUser user = CurrentUser.get();
        CaseFile c = cases.create(new CaseService.CaseForm(title, description, category, priority, subjectParty, dueDate,
                firstApprover, secondApprover), user);
        if (draftFile != null && !draftFile.isEmpty()) {
            cases.addDocument(c.getId(), null, DocumentType.PRIMARY_DRAFT, content(draftFile), "Initial draft", user);
        } else if (draftText != null && !draftText.isBlank()) {
            cases.addDocument(c.getId(), "Primary draft", DocumentType.PRIMARY_DRAFT,
                    new CaseService.NewContent("primary-draft.md", "text/markdown", draftText.getBytes(StandardCharsets.UTF_8)),
                    "Initial draft", user);
        }
        ra.addFlashAttribute("success", "Case " + c.getCaseNumber() + " created as Draft.");
        return "redirect:/cases/" + c.getId();
    }

    // ------------------------------------------------------------ detail

    @GetMapping("/{id}")
    public String detail(@PathVariable Long id, Model model) {
        CurrentUser user = CurrentUser.get();
        CaseFile c = cases.view(id, user);
        model.addAttribute("c", c);
        model.addAttribute("can", cases.allowedActions(c, user));
        model.addAttribute("audit", audit.forCase(id));
        model.addAttribute("archives", archival.forCase(id));
        model.addAttribute("steps", cases.currentSteps(c));
        model.addAttribute("docTypes", DocumentType.values());
        formModel(model);
        return "cases/detail";
    }

    @PostMapping("/{id}/metadata")
    public String updateMetadata(@PathVariable Long id, @RequestParam String title,
                                 @RequestParam(required = false) String description,
                                 @RequestParam(required = false) String category,
                                 @RequestParam(required = false) String priority,
                                 @RequestParam(required = false) String subjectParty,
                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate dueDate,
                                 @RequestParam(required = false) String firstApprover,
                                 @RequestParam(required = false) String secondApprover,
                                 RedirectAttributes ra) {
        cases.updateMetadata(id, new CaseService.CaseForm(title, description, category, priority, subjectParty, dueDate,
                firstApprover, secondApprover), CurrentUser.get());
        ra.addFlashAttribute("success", "Metadata saved.");
        return "redirect:/cases/" + id;
    }

    // ------------------------------------------------------------ documents (FR-05)

    @PostMapping("/{id}/documents")
    public String addDocument(@PathVariable Long id, @RequestParam(required = false) String name,
                              @RequestParam DocumentType docType,
                              @RequestParam(required = false) MultipartFile file,
                              @RequestParam(required = false) String text,
                              @RequestParam(required = false) String note,
                              RedirectAttributes ra) throws IOException {
        CaseService.NewContent content;
        if (file != null && !file.isEmpty()) {
            content = content(file);
        } else if (text != null && !text.isBlank()) {
            String n = name == null || name.isBlank() ? "document" : name.trim();
            content = new CaseService.NewContent(n.replaceAll("[^A-Za-z0-9._-]", "_") + ".md", "text/markdown",
                    text.getBytes(StandardCharsets.UTF_8));
        } else {
            throw new IllegalArgumentException("Choose a file to upload or type the document text.");
        }
        cases.addDocument(id, name, docType, content, note, CurrentUser.get());
        ra.addFlashAttribute("success", "Document added to the case folder.");
        return "redirect:/cases/" + id;
    }

    @GetMapping("/{id}/documents/{docId}/edit")
    public String editDocument(@PathVariable Long id, @PathVariable Long docId, Model model) {
        CaseFile c = cases.view(id, CurrentUser.get());
        var doc = c.getDocuments().stream().filter(d -> d.getId().equals(docId)).findFirst()
                .orElseThrow(() -> new com.example.caseapp.service.NotFoundException("Document not found"));
        model.addAttribute("c", c);
        model.addAttribute("doc", doc);
        model.addAttribute("current", doc.current().orElse(null));
        return "cases/edit-document";
    }

    @PostMapping("/{id}/documents/{docId}/versions")
    public String addVersion(@PathVariable Long id, @PathVariable Long docId,
                             @RequestParam(required = false) MultipartFile file,
                             @RequestParam(required = false) String text,
                             @RequestParam(required = false) String filename,
                             @RequestParam(required = false) String note,
                             RedirectAttributes ra) throws IOException {
        CaseService.NewContent content;
        if (file != null && !file.isEmpty()) {
            content = content(file);
        } else if (text != null) {
            content = new CaseService.NewContent(filename == null || filename.isBlank() ? "document.md" : filename,
                    "text/markdown", text.getBytes(StandardCharsets.UTF_8));
        } else {
            throw new IllegalArgumentException("Choose a file or edit the text.");
        }
        DocumentVersion v = cases.addVersion(id, docId, content, note, CurrentUser.get());
        ra.addFlashAttribute("success", "Saved as version " + v.getVersionNumber() + ". Earlier versions are retained.");
        return "redirect:/cases/" + id;
    }

    @GetMapping("/{id}/documents/{docId}/versions/{v}")
    public ResponseEntity<byte[]> download(@PathVariable Long id, @PathVariable Long docId, @PathVariable int v,
                                           @RequestParam(defaultValue = "false") boolean inline) {
        DocumentVersion ver = cases.version(id, docId, v, CurrentUser.get());
        boolean showInline = inline && ver.isText();
        return ResponseEntity.ok()
                .contentType(showInline ? MediaType.TEXT_PLAIN : MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, (showInline ? ContentDisposition.inline() : ContentDisposition.attachment())
                        .filename(ver.getOriginalFilename() == null ? "document" : ver.getOriginalFilename(), StandardCharsets.UTF_8)
                        .build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(ver.getContent());
    }

    // ------------------------------------------------------------ workflow actions (FR-06, FR-07)

    @PostMapping("/{id}/submit")
    public String submit(@PathVariable Long id, RedirectAttributes ra) {
        warnings(ra, workflow.submit(id, CurrentUser.get()));
        ra.addFlashAttribute("success", "Submitted to the First Approver.");
        return "redirect:/cases/" + id;
    }

    @PostMapping("/{id}/approve")
    public String approve(@PathVariable Long id, @RequestParam(required = false) String comment, RedirectAttributes ra) {
        warnings(ra, workflow.approve(id, comment, CurrentUser.get()));
        ra.addFlashAttribute("success", "Approved.");
        return "redirect:/cases/" + id;
    }

    @PostMapping("/{id}/return")
    public String returnForChanges(@PathVariable Long id, @RequestParam(required = false) String comment, RedirectAttributes ra) {
        warnings(ra, workflow.returnForChanges(id, comment, CurrentUser.get()));
        ra.addFlashAttribute("success", "Returned to the case creator for changes.");
        return "redirect:/cases/" + id;
    }

    @PostMapping("/{id}/reject")
    public String reject(@PathVariable Long id, @RequestParam(required = false) String comment, RedirectAttributes ra) {
        warnings(ra, workflow.reject(id, comment, CurrentUser.get()));
        ra.addFlashAttribute("success", "Case rejected.");
        return "redirect:/cases/" + id;
    }

    @PostMapping("/{id}/cancel")
    public String cancel(@PathVariable Long id, @RequestParam(required = false) String comment, RedirectAttributes ra) {
        warnings(ra, workflow.cancel(id, comment, CurrentUser.get()));
        ra.addFlashAttribute("success", "Case cancelled.");
        return "redirect:/cases/" + id;
    }

    @PostMapping("/{id}/retry-archive")
    public String retryArchive(@PathVariable Long id, RedirectAttributes ra) {
        warnings(ra, workflow.retryArchive(id, CurrentUser.get()));
        ra.addFlashAttribute("success", "Archive retry executed - see archival attempts below.");
        return "redirect:/cases/" + id;
    }

    // ------------------------------------------------------------

    private static void warnings(RedirectAttributes ra, WorkflowService.Outcome outcome) {
        if (outcome != null && !outcome.warnings().isEmpty()) {
            ra.addFlashAttribute("warnings", outcome.warnings());
        }
    }

    private void formModel(Model model) {
        model.addAttribute("categories", CATEGORIES);
        model.addAttribute("priorities", PRIORITIES);
        model.addAttribute("firstApprovers", users.findByRole(Role.FIRST_APPROVER));
        model.addAttribute("secondApprovers", users.findByRole(Role.SECOND_APPROVER));
    }

    private static CaseService.NewContent content(MultipartFile f) throws IOException {
        return new CaseService.NewContent(f.getOriginalFilename(), f.getContentType(), f.getBytes());
    }
}
