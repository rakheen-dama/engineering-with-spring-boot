package com.engineeringwithspringboot.dynamodb;

import com.engineeringwithspringboot.dynamodb.bookings.BookingHook;
import com.engineeringwithspringboot.dynamodb.messages.Message;
import com.engineeringwithspringboot.dynamodb.summaries.ChatLogHook;
import com.engineeringwithspringboot.dynamodb.summaries.ProjectorHook;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Test-only: every crash seam in one bean, armed per key (a buyer, a message, a chat) so that tests sharing
 * the context don't trip each other. Each armed fault fires once.
 */
public class Faults implements BookingHook, ChatLogHook, ProjectorHook {

    private final Set<String> crashAfterSeat = ConcurrentHashMap.newKeySet();
    private final Set<String> crashAfterLogWrite = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> crashProjectorAfter = new ConcurrentHashMap<>();

    /** Episode 6: die after this buyer's seat is taken, before the booking is written. */
    public void crashAfterSeat(String buyerId) {
        crashAfterSeat.add(buyerId);
    }

    /** Episode 8: die after this message is in the log, before anything else happens. */
    public void crashAfterLogWrite(String chatId, String text) {
        crashAfterLogWrite.add(chatId + "/" + text);
    }

    /** Episode 8: the projector dies after applying this chat's nth record, before checkpointing it. */
    public void crashProjectorAfter(String chatId, int nth) {
        crashProjectorAfter.put(chatId, nth);
    }

    @Override
    public void afterSeat(String eventId, String buyerId) {
        if (crashAfterSeat.remove(buyerId)) throw new SimulatedCrash("after the seat for " + buyerId);
    }

    @Override
    public void afterLogWrite(Message message) {
        if (crashAfterLogWrite.remove(message.chatId() + "/" + message.text())) {
            throw new SimulatedCrash("after writing " + message.text() + " to the log");
        }
    }

    @Override
    public void afterApply(String chatId, String sequenceNumber) {
        var left = crashProjectorAfter.computeIfPresent(chatId, (chat, n) -> n - 1);
        if (left != null && left == 0) {
            crashProjectorAfter.remove(chatId);
            throw new SimulatedCrash("projector, after applying record " + sequenceNumber);
        }
    }
}
