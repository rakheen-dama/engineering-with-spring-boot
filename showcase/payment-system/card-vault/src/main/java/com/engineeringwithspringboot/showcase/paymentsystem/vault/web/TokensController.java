package com.engineeringwithspringboot.showcase.paymentsystem.vault.web;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.cards.Cards;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Tokens for the card fields' script. An encrypted card is the only kind there is: a plain one is an unknown field. */
@RestController
class TokensController {

    record NewToken(@NotNull @Valid EncryptedCard encryptedCard) {
    }

    record EncryptedCard(@NotNull @Min(1) @Max(1) Integer version, @NotBlank String keyId, @NotBlank String ciphertext) {
    }

    record Token(String id, String object, Card card) {
    }

    record Card(String brand, String last4, int expMonth, int expYear) {
    }

    private final Cards cards;

    TokensController(Cards cards) {
        this.cards = cards;
    }

    @PostMapping("/v1/tokens")
    @ResponseStatus(HttpStatus.CREATED)
    Token create(@RequestHeader("X-Merchant-Id") String merchantId, @Valid @RequestBody NewToken request) {
        var encrypted = request.encryptedCard();
        var token = cards.tokenize(merchantId, encrypted.keyId(), encrypted.ciphertext());
        return new Token(token.id(), "token",
                new Card(token.brand(), token.last4(), token.expMonth(), token.expYear()));
    }
}
