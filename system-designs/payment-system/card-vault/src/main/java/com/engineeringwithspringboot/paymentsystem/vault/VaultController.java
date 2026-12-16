package com.engineeringwithspringboot.paymentsystem.vault;

import com.engineeringwithspringboot.paymentsystem.vault.Cards.CardDetails;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tokens, created from the customer's browser through the gateway (which authenticates the merchant by its
 * publishable key and passes {@code X-Merchant-Id}). The card arrives as fields (hosted-fields) or as RSA-OAEP
 * ciphertext of those fields (encrypted-fields).
 */
@RestController
class VaultController {

    private final Cards cards;
    private final FieldKeys keys;
    private final JsonMapper json;

    VaultController(Cards cards, FieldKeys keys, JsonMapper json) {
        this.cards = cards;
        this.keys = keys;
        this.json = json;
    }

    record TokenRequest(CardDetails card, String encryptedCard) {
    }

    record TokenCard(String last4, String brand, int expMonth, int expYear) {
    }

    record Token(String id, String object, TokenCard card) {
    }

    @PostMapping("/v1/tokens")
    ResponseEntity<Token> create(@RequestHeader("X-Merchant-Id") String merchantId, @RequestBody TokenRequest request) {
        CardDetails details;
        if (request.encryptedCard() != null) {
            details = json.readValue(new String(keys.decrypt(request.encryptedCard()), StandardCharsets.UTF_8),
                    CardDetails.class);
        } else if (request.card() != null) {
            details = request.card();
        } else {
            throw new BadCard("give card or encryptedCard");
        }
        var card = cards.tokenize(merchantId, details);
        return ResponseEntity.status(HttpStatus.CREATED).body(new Token(card.token(), "token",
                new TokenCard(card.last4(), card.brand(), card.expMonth(), card.expYear())));
    }

    @ExceptionHandler(BadCard.class)
    ResponseEntity<Map<String, Object>> badCard(BadCard e) {
        return ResponseEntity.badRequest().body(Map.of("error",
                Map.of("type", "card_error", "message", e.getMessage()), "declineCode", "invalid_payment_method"));
    }
}
