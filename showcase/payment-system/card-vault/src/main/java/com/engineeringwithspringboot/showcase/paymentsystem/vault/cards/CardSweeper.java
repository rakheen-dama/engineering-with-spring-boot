package com.engineeringwithspringboot.showcase.paymentsystem.vault.cards;

import com.engineeringwithspringboot.showcase.paymentsystem.vault.VaultProperties;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Erases the numbers nobody else will: of a charge whose process died between using the token and erasing it, and of
 * tokens never used. Also deletes rows past their retention. Plain conditional statements, so any number of instances may
 * run it.
 */
@Component
class CardSweeper {

    private static final Logger log = LoggerFactory.getLogger(CardSweeper.class);

    private final Cards cards;
    private final Duration longestCharge;
    private final Duration retention;

    CardSweeper(Cards cards, VaultProperties properties) {
        this.cards = cards;
        // Past the network deadline nobody is using the number any more; the rest is for committing the erase itself.
        this.longestCharge = properties.network().timeout().plusSeconds(2);
        this.retention = properties.tokenRetention();
    }

    @Scheduled(fixedDelayString = "${vault.sweep-interval}")
    void sweep() {
        try {
            int erased = cards.eraseLeftovers(longestCharge);
            if (erased > 0) {
                log.info("erased {} card numbers left behind", erased);
            }
            cards.deleteErasedBefore(retention);
        } catch (DataAccessException e) {
            log.warn("card numbers left behind are not erased yet: {}", e.getClass().getSimpleName());
        }
    }
}
