package com.example.caseapp.service;

import com.example.caseapp.rules.CaseContext;
import com.example.caseapp.rules.RuleRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Evaluates a {@link CaseContext} fact against the DRL files currently loaded from the rules folder.
 * Applies default-deny when no rule allowed the action.
 */
@Service
public class RuleEngineService {

    private static final Logger log = LoggerFactory.getLogger(RuleEngineService.class);

    private final RuleRepository rules;

    public RuleEngineService(RuleRepository rules) {
        this.rules = rules;
    }

    public CaseContext evaluate(CaseContext ctx) {
        rules.evaluate(ctx);
        if (!ctx.isAllowed() && ctx.getReasons().isEmpty() && !ctx.getAction().startsWith("ROUTE_")) {
            ctx.block("You are not authorised to perform '" + ctx.getAction() + "' on a case in status "
                    + ctx.getStatus() + " with your role(s).");
        }
        log.debug("Rules fired {} -> {}", ctx.getFiredRules(), ctx);
        return ctx;
    }
}
