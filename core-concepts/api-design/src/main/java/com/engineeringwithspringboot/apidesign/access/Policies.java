package com.engineeringwithspringboot.apidesign.access;

import com.engineeringwithspringboot.apidesign.errors.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The policy in force: {@code role-and-owner}. Only with the demo knob {@code ewsb.demo.client-selects-policies=true}
 * (this module's application.yaml, so tests and bootRun can compare policies) may {@code ?access=} pick another.
 * A real API never takes its authorization policy, or its rate limiter, from the request.
 */
@Component
public class Policies {

    private final Map<String, AccessPolicy> policies;
    private final boolean clientSelects;

    Policies(Map<String, AccessPolicy> policies,
             @Value("${ewsb.demo.client-selects-policies:false}") boolean clientSelects) {
        this.policies = policies;
        this.clientSelects = clientSelects;
    }

    public AccessPolicy of(HttpServletRequest request) {
        return named(request.getParameter(AccessPolicy.PARAMETER));
    }

    public AccessPolicy named(String name) {
        if (!clientSelects || name == null) return policies.get(AccessPolicy.DEFAULT);
        var policy = policies.get(name);
        if (policy == null) throw ApiException.badRequest("UNKNOWN_STRATEGY", "Unknown access policy: " + name);
        return policy;
    }
}
