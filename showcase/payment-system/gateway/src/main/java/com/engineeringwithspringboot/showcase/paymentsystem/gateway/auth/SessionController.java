package com.engineeringwithspringboot.showcase.paymentsystem.gateway.auth;

import com.engineeringwithspringboot.showcase.paymentsystem.gateway.GatewayProperties.User;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.support.Refused;
import com.engineeringwithspringboot.showcase.paymentsystem.gateway.support.Refused.Code;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/session")
class SessionController {

    record SignIn(@NotNull @Size(max = 64) String username, @NotNull @Size(max = 128) String password) {

        @Override
        public String toString() {
            return "SignIn";
        }
    }

    record Session(String username, String role, Merchant merchant) {

        record Merchant(String id, String name) {
        }

        static Session of(User user) {
            return new Session(user.username(), user.role().name().toLowerCase(),
                    user.role() == User.Role.MERCHANT ? new Merchant(user.merchantId(), user.merchantName()) : null);
        }
    }

    private final Accounts accounts;
    private final SignInAttempts attempts;
    private final DashboardSession session;
    private final CsrfTokenRepository csrfTokens;

    SessionController(Accounts accounts, SignInAttempts attempts, DashboardSession session,
                      CsrfTokenRepository csrfTokens) {
        this.accounts = accounts;
        this.attempts = attempts;
        this.session = session;
        this.csrfTokens = csrfTokens;
    }

    @Operation(summary = "Who is signed in; also hands out the XSRF-TOKEN cookie, signed in or not")
    @GetMapping
    Session whoAmI(@AuthenticationPrincipal Caller caller, @Parameter(hidden = true) CsrfToken csrf) {
        csrf.getToken();   // reading it is what sets the cookie
        if (caller == null) {
            throw new Refused(Code.NOT_SIGNED_IN, "sign in first");
        }
        return accounts.find(caller.username()).map(Session::of).orElseThrow();
    }

    @Operation(summary = "Sign in", description = "Needs the X-XSRF-TOKEN header. The session gets a new id.")
    @PostMapping
    Session signIn(@Valid @RequestBody SignIn body, HttpServletRequest request, HttpServletResponse response) {
        if (!attempts.allowed(body.username())) {
            response.setHeader("Retry-After", String.valueOf(SignInAttempts.WINDOW.toSeconds()));
            throw new Refused(Code.TOO_MANY_ATTEMPTS, "too many tries for this username; wait a minute");
        }
        var user = accounts.check(body.username(), body.password())
                .orElseThrow(() -> new Refused(Code.BAD_CREDENTIALS, "wrong username or password"));
        attempts.clear(body.username());
        session.start(request, user);
        csrfTokens.saveToken(csrfTokens.generateToken(request), request, response);
        return Session.of(user);
    }

    @Operation(summary = "Sign out", description = "The session is gone from Redis, so its cookie is worth nothing.")
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signOut(HttpServletRequest request) {
        session.end(request);
    }
}
