package com.engineeringwithspringboot.showcase.youtube.video.positions;

import com.engineeringwithspringboot.showcase.youtube.video.clips.Clip;
import com.engineeringwithspringboot.showcase.youtube.video.clips.ClipReader;
import com.engineeringwithspringboot.showcase.youtube.video.clips.Clips;
import com.engineeringwithspringboot.showcase.youtube.video.people.Person;
import com.engineeringwithspringboot.showcase.youtube.video.positions.LivePositions.Answer;
import com.engineeringwithspringboot.showcase.youtube.video.positions.LivePositions.Result;
import com.engineeringwithspringboot.showcase.youtube.video.redis.RedisGate;
import com.engineeringwithspringboot.showcase.youtube.video.support.Fact;
import com.engineeringwithspringboot.showcase.youtube.video.support.Refused;
import com.engineeringwithspringboot.showcase.youtube.video.support.Refused.Code;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Where people stopped (contracts/positions.md): Redis first, Postgres within 5 s, and read from either. */
@Service
class Positions {

    static final int MOST = 12;
    private static final Fact FROM_REDIS = new Fact("position-from-redis", "position from Redis");
    private static final Fact FROM_POSTGRES = new Fact("position-from-postgres", "position from Postgres");
    private static final Fact WITHOUT_REDIS =
            new Fact("position-from-postgres", "position from Postgres: Redis isn't answering");

    record Viewing(long number, double startAt, List<Fact> facts) {
    }

    record PickUp(Clip clip, Position position) {
    }

    record PickUps(List<PickUp> items, List<Fact> facts) {
    }

    private final ClipReader reader;
    private final Clips clips;
    private final LivePositions live;
    private final PositionTable table;
    private final RedisGate gate;

    Positions(ClipReader reader, Clips clips, LivePositions live, PositionTable table, RedisGate gate) {
        this.reader = reader;
        this.clips = clips;
        this.live = live;
        this.table = table;
        this.gate = gate;
    }

    /** Somebody opens a clip. Changes nothing about the position: only a report does. */
    Viewing open(Person person, UUID id) {
        var clip = reader.ready(id);
        long number = table.nextViewing();
        var place = new Place(person.id(), id);
        Optional<Position> position;
        Fact from;
        try {
            position = live.find(place);
            from = FROM_REDIS;
            if (position.isEmpty()) {
                position = table.find(place);
                from = FROM_POSTGRES;
            }
        } catch (RedisGate.Away e) {
            position = table.find(place);
            from = WITHOUT_REDIS;
        }
        double startAt = position.map(p -> Position.startAt(p.seconds(), clip.lengthSeconds())).orElse(0.0);
        return new Viewing(number, startAt, position.isEmpty() ? List.of() : List.of(from));
    }

    /**
     * Saves a report unless a later one was here first. While Redis is away nothing else is asked: Postgres would get
     * every viewer's report at the worst moment.
     */
    Answer report(Person person, UUID id, long viewing, long order, double seconds) {
        if (!gate.isOpen()) {
            throw notSaved();
        }
        double position = Math.min(seconds, reader.ready(id).lengthSeconds());
        var place = new Place(person.id(), id);
        try {
            var answer = live.report(place, viewing, order, position);
            return answer.result() != Result.UNKNOWN ? answer
                    : live.report(place, viewing, order, position, table.find(place));
        } catch (RedisGate.Away e) {
            throw notSaved();
        }
    }

    /** The clips this person may want to pick up, the one reported last first. */
    PickUps pickUps(Person person) {
        var positions = table.recent(person.id(), MOST);
        var fact = FROM_REDIS;
        try {
            live.find(List.copyOf(positions.keySet())).forEach((place, position) ->
                    positions.merge(place, position, (there, here) -> here.isNewerThan(there) ? here : there));
        } catch (RedisGate.Away e) {
            fact = WITHOUT_REDIS;
        }
        Map<UUID, Clip> byId = clips.find(positions.keySet().stream().map(Place::clip).toList()).stream()
                .filter(Clip::isReady).collect(Collectors.toMap(Clip::id, Function.identity()));
        var items = positions.entrySet().stream()
                .filter(e -> byId.containsKey(e.getKey().clip()))
                .map(e -> new PickUp(byId.get(e.getKey().clip()), e.getValue()))
                .filter(p -> Position.startAt(p.position().seconds(), p.clip().lengthSeconds()) > 0)
                .sorted(Comparator.comparing((PickUp p) -> p.position().reportedAt()).reversed())
                .limit(MOST).toList();
        return new PickUps(items, List.of(fact));
    }

    private static Refused notSaved() {
        return new Refused(Code.POSITIONS_UNAVAILABLE, "your position isn't being saved right now");
    }
}
