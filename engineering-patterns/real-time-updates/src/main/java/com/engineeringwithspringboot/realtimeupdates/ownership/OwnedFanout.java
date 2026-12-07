package com.engineeringwithspringboot.realtimeupdates.ownership;

import com.engineeringwithspringboot.realtimeupdates.fanout.Fanout;
import com.engineeringwithspringboot.realtimeupdates.fanout.LocalSubscribers;
import com.engineeringwithspringboot.realtimeupdates.messages.Message;
import java.net.URI;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/**
 * Episode 7. Every room has one owner instance, and all of the room's connections live there:
 * a client that connects anywhere else is redirected to the owner ({@link #ownerElsewhere}).
 * So per-room state (here: presence) is complete on one machine.
 *
 * <p>The write path: after commit, the instance that took the write works out the owner and
 * forwards the message to it ({@code POST /internal/rooms/{id}/deliver}), which hands it to its
 * local connections. When membership changes, each instance lets go of the rooms it no longer
 * owns; those clients reconnect, are redirected to the new owner, and resume from Last-Event-ID.
 *
 * <p>What it costs: a coordination service, redirects, and a window during a membership change
 * when instances disagree on owners. A message forwarded on a stale view reaches the old owner,
 * after its clients have left; they get it with the next message (gap fill) or on reconnect. The
 * lesson's fuller answer is to send to both old and new owner until the move is done.
 */
class OwnedFanout implements Fanout {

    private static final Logger log = LoggerFactory.getLogger(OwnedFanout.class);

    private final LocalSubscribers local;
    private final Membership membership;
    private final Placement placement;
    private final RestClient http = RestClient.create();

    OwnedFanout(LocalSubscribers local, Membership membership, Placement placement) {
        this.local = local;
        this.membership = membership;
        this.placement = placement;
        membership.onChange(this::letGoOfRoomsThatMoved);
    }

    @Override
    public void publish(Message message) {
        var owner = owner(message.roomId());
        if (owner.equals(membership.self())) {
            local.dispatch(message);
            return;
        }
        try {
            http.post().uri(owner + "/internal/rooms/{id}/deliver", message.roomId())
                    .contentType(MediaType.APPLICATION_JSON).body(message).retrieve().toBodilessEntity();
        } catch (RuntimeException e) {
            log.debug("could not forward to {}: {}", owner, e.toString()); // its clients catch up later
        }
    }

    @Override
    public Subscription subscribe(long roomId, Listener listener) {
        return local.add(roomId, listener);
    }

    @Override
    public Optional<URI> ownerElsewhere(long roomId) {
        var owner = owner(roomId);
        return owner.equals(membership.self()) ? Optional.empty() : Optional.of(URI.create(owner));
    }

    private String owner(long roomId) {
        var members = membership.members();
        return members.isEmpty() ? membership.self() : placement.ownerOf(roomId, members);
    }

    private void letGoOfRoomsThatMoved() {
        for (long roomId : local.rooms()) {
            if (ownerElsewhere(roomId).isPresent()) local.evict(roomId);
        }
    }
}
