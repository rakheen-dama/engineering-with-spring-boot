package com.engineeringwithspringboot.showcase.digitalwallet.funding.cashouts;

import com.engineeringwithspringboot.showcase.digitalwallet.funding.methods.PaymentMethod;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.MoneyRequest;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.RequestFacts;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Requests;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.requests.Step;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Fact;
import com.engineeringwithspringboot.showcase.digitalwallet.funding.support.Page;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/** A cash-out as the API shows it. */
record CashOutView(String id, long amount, PaymentMethod.View paymentMethod, String status, String failureCode, String learnedBy,
                 List<Step> steps, Instant nextCheckAt, Instant createdAt, List<Fact> facts) {

    @Component("cashoutsViews")
    static class Views {

        private final Requests requests;
        private final RequestFacts facts;

        Views(Requests requests, RequestFacts facts) {
            this.requests = requests;
            this.facts = facts;
        }

        CashOutView of(MoneyRequest request, List<Fact> extraFacts) {
            return view(request, requests.steps(List.of(request.id())).getOrDefault(request.id(), List.of()), extraFacts);
        }

        Page<CashOutView> of(Page<MoneyRequest> page) {
            var steps = requests.steps(page.items().stream().map(MoneyRequest::id).toList());
            return page.map(request -> view(request, steps.getOrDefault(request.id(), List.of()), List.of()));
        }

        private CashOutView view(MoneyRequest r, List<Step> steps, List<Fact> extraFacts) {
            return new CashOutView(r.id(), r.amount(), r.method().view(), r.status().key(), r.reasonCode(), r.learnedBy(),
                    steps, r.unsettled() ? r.nextCheckAt() : null, r.createdAt(),
                    Stream.concat(extraFacts.stream(), facts.of(r).stream()).toList());
        }
    }
}
