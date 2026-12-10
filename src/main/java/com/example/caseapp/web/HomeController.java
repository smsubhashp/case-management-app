package com.example.caseapp.web;

import com.example.caseapp.security.CurrentUser;
import com.example.caseapp.service.CaseService;
import com.example.caseapp.service.NotificationService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;

@Controller
public class HomeController {

    private final CaseService cases;
    private final NotificationService notifications;

    public HomeController(CaseService cases, NotificationService notifications) {
        this.cases = cases;
        this.notifications = notifications;
    }

    @GetMapping("/login")
    public String login() {
        return "login";
    }

    @GetMapping("/")
    public String dashboard(Model model) {
        CurrentUser user = CurrentUser.get();
        model.addAttribute("queue", cases.workQueue(user));
        model.addAttribute("recent", cases.search(new CaseService.SearchCriteria(null, null, null, null, null, null, null), user)
                .stream().limit(10).toList());
        model.addAttribute("notifications", notifications.latest(user.username()));
        return "dashboard";
    }

    @PostMapping("/notifications/read")
    public String markRead() {
        notifications.markAllRead(CurrentUser.get().username());
        return "redirect:/";
    }
}
