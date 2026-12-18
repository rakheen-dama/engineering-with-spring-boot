package com.engineeringwithspringboot.showcase.digitalwallet.wallet.web;

import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Account;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Accounts;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Person;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Switcher;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.accounts.Switcher.PersonToActAs;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.NotFound;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused;
import com.engineeringwithspringboot.showcase.digitalwallet.wallet.support.Refused.Code;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.hibernate.validator.constraints.CodePointLength;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Who has an account, and opening one. The gateway answers the first two only while its account switcher is on. */
@RestController
class PeopleController {

    static final String HANDLE = "[a-z0-9-]{3,30}";
    static final String HANDLE_MESSAGE = "must be 3 to 30 of a-z, 0-9 and -";

    record People(List<PersonToActAs> items) {
    }

    record NewAccount(
            @NotNull(message = "is required") @Pattern(regexp = HANDLE, message = HANDLE_MESSAGE) String handle,
            @NotBlank(message = "must not be blank") @CodePointLength(max = 80, message = "must be at most 80 characters")
            String name,
            @NotNull(message = "is required") @Pattern(regexp = "person|shop", message = "must be person or shop")
            String kind) {
    }

    private final Accounts accounts;
    private final Switcher switcher;
    private final Callers callers;

    PeopleController(Accounts accounts, Switcher switcher, Callers callers) {
        this.accounts = accounts;
        this.switcher = switcher;
        this.callers = callers;
    }

    @Operation(summary = "The account switcher's list", description = "The only place that gives out user ids. Newest first, "
            + "at most 50, without the crowd's customers (crowd-...) unless q begins with that too.")
    @GetMapping("/api/switcher/people")
    People peopleToActAs(
            @Parameter(description = "the beginning of a handle; an exact match comes first")
            @RequestParam(defaultValue = "")
            @Pattern(regexp = "[^\\x00]{0,30}", message = "must be at most 30 characters, none of them NUL") String q) {
        return new People(switcher.people(q));
    }

    @Operation(summary = "Open an account, for a person or a shop", description = "A shop is an account many people pay at "
            + "once; it can't be changed later. 409 handle-taken.")
    @PostMapping("/api/people")
    @ResponseStatus(HttpStatus.CREATED)
    PersonToActAs open(@Valid @RequestBody NewAccount request) {
        var kind = request.kind().equals("shop") ? Account.Kind.SHOP : Account.Kind.PERSON;
        return accounts.open(kind, request.handle(), request.name()).map(switcher::person)
                .orElseThrow(() -> new Refused(Code.HANDLE_TAKEN, "somebody has this handle already"));
    }

    @Operation(summary = "Who has this handle, to pay them")
    @GetMapping("/api/people/{handle}")
    Person find(@Parameter(hidden = true) @RequestHeader(Callers.USER) String userId, @PathVariable String handle) {
        callers.person(userId);
        if (!handle.matches(HANDLE)) {
            throw new NotFound("nobody here has this handle");
        }
        return accounts.withHandle(handle).map(Person::of)
                .orElseThrow(() -> new NotFound("nobody here has this handle"));
    }
}
