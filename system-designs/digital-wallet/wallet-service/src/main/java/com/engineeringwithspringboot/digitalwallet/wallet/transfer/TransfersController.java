package com.engineeringwithspringboot.digitalwallet.wallet.transfer;

import com.engineeringwithspringboot.digitalwallet.wallet.replica.ReadAfter;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /transfers}: 201 for a new transfer, 200 with {@code Idempotent-Replayed: true} for a retry of one
 * (episode 5), 202 for a cross-shard transfer still on its way (episode 12). The reply carries a
 * {@code Wallet-Read-After} token: send it back on a balance read to see this write (episode 11).
 */
@RestController
class TransfersController {

    record Body(String from, String to, long amount) {
    }

    private final TransferService transfers;
    private final ReadAfter readAfter;

    TransfersController(TransferService transfers, ReadAfter readAfter) {
        this.transfers = transfers;
        this.readAfter = readAfter;
    }

    @PostMapping("/transfers")
    ResponseEntity<TransferResult> transfer(@RequestHeader(value = "Idempotency-Key", required = false) String key,
                                            @RequestBody Body body) {
        var result = transfers.transfer(new TransferRequest(body.from(), body.to(), body.amount(), key));
        var status = result.replayed() ? HttpStatus.OK
                : result.status().equals("PENDING") ? HttpStatus.ACCEPTED : HttpStatus.CREATED;
        var response = ResponseEntity.status(status);
        if (result.replayed()) {
            response.header("Idempotent-Replayed", "true");
        }
        readAfter.token(body.from()).ifPresent(token -> response.header(ReadAfter.HEADER, token));
        return response.body(result);
    }

    @GetMapping("/transfers/{id}")
    TransferResult transfer(@PathVariable UUID id) {
        return transfers.find(id);
    }
}
