package com.example.caseapp.web;

import com.example.caseapp.security.CurrentUser;
import com.example.caseapp.user.UserAdminService;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
public class AccountController {

    private final UserAdminService users;

    public AccountController(UserAdminService users) {
        this.users = users;
    }

    @GetMapping("/account")
    public String account() {
        return "account";
    }

    @PostMapping("/account/password")
    public String changePassword(@RequestParam String currentPassword, @RequestParam String newPassword,
                                 @RequestParam String confirmPassword, RedirectAttributes ra) {
        if (!newPassword.equals(confirmPassword)) {
            throw new IllegalArgumentException("New password and confirmation do not match.");
        }
        users.changeOwnPassword(CurrentUser.get().username(), currentPassword, newPassword);
        ra.addFlashAttribute("success", "Password changed.");
        return "redirect:/account";
    }
}
