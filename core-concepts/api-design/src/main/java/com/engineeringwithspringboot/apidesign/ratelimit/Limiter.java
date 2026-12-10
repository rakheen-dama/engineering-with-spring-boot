package com.engineeringwithspringboot.apidesign.ratelimit;

import com.engineeringwithspringboot.apidesign.security.Caller;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Episode 9: who shares a budget. {@code per-caller} is always on, unless the demo knob
 * {@code ewsb.demo.client-selects-policies} lets {@code ?limiter=} choose (and its absence turn limits off, so the
 * other episodes' tests never meet a 429).
 */
public interface Limiter {

    String PARAMETER = "limiter";

    Limit limitFor(HttpServletRequest request, Caller caller, RateLimitProperties limits);
}
