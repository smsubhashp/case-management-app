package com.example.caseapp.web;

import com.example.caseapp.audit.AuditService;
import com.example.caseapp.rules.RuleRepository;
import com.example.caseapp.security.CurrentUser;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Shows which DRL files / rules are active and lets the user administrator force a reload. */
@Controller
public class RulesController {

    private final RuleRepository rules;
    private final AuditService audit;

    public RulesController(RuleRepository rules, AuditService audit) {
        this.rules = rules;
        this.audit = audit;
    }

    @GetMapping("/rules")
    public String status(Model model) {
        model.addAttribute("rs", rules.status());
        return "rules";
    }

    @PostMapping("/admin/rules/reload")
    public String reload(RedirectAttributes ra) {
        RuleRepository.Status s = rules.reload("manual reload");
        audit.record(null, CurrentUser.get().username(), "RULES_RELOADED",
                s.errors().isEmpty() ? s.ruleNames().size() + " rules active" : "Reload failed: " + s.errors());
        if (s.errors().isEmpty()) {
            ra.addFlashAttribute("success", "Rules reloaded: " + s.ruleNames().size() + " rules active.");
        } else {
            ra.addFlashAttribute("errors", s.errors());
        }
        return "redirect:/rules";
    }
}
