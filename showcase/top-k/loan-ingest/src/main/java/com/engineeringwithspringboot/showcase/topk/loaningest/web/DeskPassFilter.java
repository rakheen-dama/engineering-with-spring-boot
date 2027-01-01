package com.engineeringwithspringboot.showcase.topk.loaningest.web;

import com.engineeringwithspringboot.showcase.topk.loaningest.loans.DeskPasses;
import com.engineeringwithspringboot.showcase.topk.loaningest.loans.LoansController;
import com.engineeringwithspringboot.showcase.topk.loaningest.support.Refused;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Who hands in is settled before the body is read, and after the caller's token (contracts/desk-pass.md). */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 6)
class DeskPassFilter extends OncePerRequestFilter {

    private final DeskPasses passes;

    DeskPassFilter(DeskPasses passes) {
        this.passes = passes;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(LoansController.PATH);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String deskId;
        try {
            deskId = passes.deskOf(request.getHeader(HttpHeaders.AUTHORIZATION));
        } catch (Refused e) {
            Problems.write(response, e.code());
            return;
        }
        request.setAttribute(LoansController.DESK, deskId);
        chain.doFilter(request, response);
    }
}
