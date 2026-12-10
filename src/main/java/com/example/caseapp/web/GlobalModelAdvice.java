package com.example.caseapp.web;

import com.example.caseapp.service.NotFoundException;
import com.example.caseapp.service.NotificationService;
import com.example.caseapp.service.WorkflowDeniedException;
import com.example.caseapp.user.CsvUserStore;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

@ControllerAdvice
public class GlobalModelAdvice {

    private static final Logger log = LoggerFactory.getLogger(GlobalModelAdvice.class);

    private final NotificationService notifications;
    private final CsvUserStore users;

    public GlobalModelAdvice(NotificationService notifications, CsvUserStore users) {
        this.notifications = notifications;
        this.users = users;
    }

    @ModelAttribute
    public void common(Model model) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
            model.addAttribute("unreadCount", notifications.unread(auth.getName()));
            users.find(auth.getName()).ifPresent(u -> model.addAttribute("me", u));
        }
    }

    /** Business-rule denials go back to the page the user came from with the reasons. */
    @ExceptionHandler({WorkflowDeniedException.class, IllegalArgumentException.class,
            ObjectOptimisticLockingFailureException.class, MaxUploadSizeExceededException.class})
    public String businessError(Exception e, HttpServletRequest req, RedirectAttributes ra) {
        List<String> msgs = switch (e) {
            case WorkflowDeniedException w -> w.getReasons();
            case ObjectOptimisticLockingFailureException o ->
                    List.of("The case was changed by someone else at the same time. Please review and try again.");
            case MaxUploadSizeExceededException m -> List.of("The file is larger than the allowed maximum size.");
            default -> List.of(e.getMessage());
        };
        ra.addFlashAttribute("errors", msgs);
        String referer = req.getHeader("Referer");
        return "redirect:" + (referer != null && referer.startsWith(req.getScheme() + "://" + req.getServerName())
                ? referer.substring(referer.indexOf('/', referer.indexOf("//") + 2)) : "/");
    }

    @ExceptionHandler(NotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public String notFound(NotFoundException e, Model model) {
        model.addAttribute("message", e.getMessage());
        common(model);
        return "error-page";
    }

    @ExceptionHandler(AccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public String forbidden(AccessDeniedException e, Model model) {
        model.addAttribute("message", "Access denied: " + e.getMessage());
        common(model);
        return "error-page";
    }
}
