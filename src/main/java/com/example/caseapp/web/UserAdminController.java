package com.example.caseapp.web;

import com.example.caseapp.audit.AuditService;
import com.example.caseapp.security.CurrentUser;
import com.example.caseapp.user.CsvUserStore;
import com.example.caseapp.user.Role;
import com.example.caseapp.user.UserAdminService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** User maintenance screens - changes are persisted to users.csv. */
@Controller
@RequestMapping("/admin")
public class UserAdminController {

    private final UserAdminService service;
    private final CsvUserStore store;
    private final AuditService audit;

    public UserAdminController(UserAdminService service, CsvUserStore store, AuditService audit) {
        this.service = service;
        this.store = store;
        this.audit = audit;
    }

    @GetMapping("/users")
    public String list(Model model) {
        model.addAttribute("users", service.list());
        model.addAttribute("roles", Role.values());
        model.addAttribute("csvPath", store.getCsvPath());
        return "admin/users";
    }

    @GetMapping("/users/{username}")
    public String edit(@PathVariable String username, Model model) {
        model.addAttribute("u", service.get(username));
        model.addAttribute("roles", Role.values());
        return "admin/user-edit";
    }

    @PostMapping("/users")
    public String create(@RequestParam String username, @RequestParam String password,
                         @RequestParam(required = false) String fullName, @RequestParam(required = false) String email,
                         @RequestParam(required = false) List<Role> roles,
                         @RequestParam(defaultValue = "false") boolean enabled, RedirectAttributes ra) {
        service.create(CurrentUser.get().username(), username, password, fullName, email, toSet(roles), enabled);
        ra.addFlashAttribute("success", "User " + username + " created.");
        return "redirect:/admin/users";
    }

    @PostMapping("/users/{username}")
    public String update(@PathVariable String username, @RequestParam(required = false) String fullName,
                         @RequestParam(required = false) String email, @RequestParam(required = false) List<Role> roles,
                         @RequestParam(defaultValue = "false") boolean enabled, RedirectAttributes ra) {
        service.update(CurrentUser.get().username(), username, fullName, email, toSet(roles), enabled);
        ra.addFlashAttribute("success", "User " + username + " updated.");
        return "redirect:/admin/users";
    }

    @PostMapping("/users/{username}/password")
    public String resetPassword(@PathVariable String username, @RequestParam String newPassword, RedirectAttributes ra) {
        service.resetPassword(CurrentUser.get().username(), username, newPassword);
        ra.addFlashAttribute("success", "Password reset for " + username + ".");
        return "redirect:/admin/users";
    }

    @PostMapping("/users/{username}/delete")
    public String delete(@PathVariable String username, RedirectAttributes ra) {
        service.delete(CurrentUser.get().username(), username);
        ra.addFlashAttribute("success", "User " + username + " deleted.");
        return "redirect:/admin/users";
    }

    @GetMapping("/audit")
    public String audit(Model model) {
        model.addAttribute("audit", audit.latest(300));
        return "admin/audit";
    }

    private static Set<Role> toSet(List<Role> roles) {
        return roles == null || roles.isEmpty() ? EnumSet.noneOf(Role.class) : EnumSet.copyOf(roles);
    }
}
