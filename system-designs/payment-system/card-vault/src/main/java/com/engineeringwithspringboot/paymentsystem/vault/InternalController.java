package com.engineeringwithspringboot.paymentsystem.vault;

import com.engineeringwithspringboot.paymentsystem.vault.Cards.CardDetails;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * payment-service's way to the network. It sends a token (or, from a merchant's server, the card itself, which is
 * tokenized first); the vault decrypts the number, sends the authorization under payment-service's reference, and
 * answers with the outcome and the token. Never with the number.
 */
@RestController
@RequestMapping("/internal")
class InternalController {

    private final Cards cards;
    private final NetworkClient network;

    InternalController(Cards cards, NetworkClient network) {
        this.cards = cards;
        this.network = network;
    }

    record AuthorizeRequest(String reference, String order, String merchantId, long amount, String currency,
                            String token, CardDetails card) {
    }

    /** {@code status}: approved | declined. */
    record AuthorizeResponse(String status, String token, String last4, String authCode, String declineCode) {
    }

    @PostMapping("/authorize")
    ResponseEntity<AuthorizeResponse> authorize(@RequestBody AuthorizeRequest request) {
        var card = request.token() != null
                ? cards.find(request.merchantId(), request.token()).orElseThrow(() -> new BadCard("no such token"))
                : cards.tokenize(request.merchantId(), request.card());
        try {
            var result = network.authorize(new NetworkClient.AuthorizationRequest(request.reference(), request.order(),
                    request.merchantId(), card.number(), card.expMonth(), card.expYear(), request.amount(),
                    request.currency()));
            var approved = "APPROVED".equals(result.status());
            return ResponseEntity.ok(new AuthorizeResponse(approved ? "approved" : "declined", card.token(),
                    card.last4(), result.authCode(), result.declineCode()));
        } catch (NetworkClient.NoAnswer e) {
            // 504: we asked, and don't know what the network did. The token still goes back with it.
            return ResponseEntity.status(504).body(new AuthorizeResponse("unknown", card.token(), card.last4(), null, null));
        }
    }

    record ReversalRequest(String reference) {
    }

    @PostMapping("/reversals")
    ResponseEntity<Void> reverse(@RequestBody ReversalRequest request) {
        try {
            return network.reverse(request.reference()).isPresent()
                    ? ResponseEntity.ok().build()
                    : ResponseEntity.notFound().build();
        } catch (NetworkClient.NoAnswer e) {
            return ResponseEntity.status(504).build();
        }
    }

    @ExceptionHandler(BadCard.class)
    ResponseEntity<AuthorizeResponse> badCard(BadCard e) {
        return ResponseEntity.badRequest().body(new AuthorizeResponse("declined", null, null, null, "invalid_payment_method"));
    }
}
