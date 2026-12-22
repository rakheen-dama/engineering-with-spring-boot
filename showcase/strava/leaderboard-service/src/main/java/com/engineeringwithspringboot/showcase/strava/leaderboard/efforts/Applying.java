package com.engineeringwithspringboot.showcase.strava.leaderboard.efforts;

import com.engineeringwithspringboot.showcase.strava.leaderboard.boards.Board;
import com.engineeringwithspringboot.showcase.strava.leaderboard.boards.BoardWriter;
import java.util.LinkedHashSet;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What an event does. It only says that something about an activity changed: the athlete's metres are added up again from
 * the efforts and put on the boards as they are, so any event can come again. The boards that the activity was on before
 * are included: a run corrected to a ride leaves the runs.
 *
 * <p>The boards are written before the transaction commits. If it fails after that, the event comes again and finds
 * {@code before} unchanged; committing first would leave a crash in between with no memory of the old boards.
 */
@Component
class Applying {

    private final TransactionTemplate tx;
    private final Locks locks;
    private final Efforts efforts;
    private final BoardWriter boards;

    Applying(TransactionTemplate tx, Locks locks, Efforts efforts, BoardWriter boards) {
        this.tx = tx;
        this.locks = locks;
        this.efforts = efforts;
        this.boards = boards;
    }

    void apply(Effort effort) {
        tx.executeWithoutResult(_ -> {
            locks.athlete(effort.athleteId());
            var touched = new LinkedHashSet<Board>();
            efforts.find(effort.athleteId(), effort.activityId()).ifPresent(before -> touched.addAll(before.boards()));
            efforts.save(effort);
            touched.addAll(effort.boards());
            boards.put(touched.stream().filter(Board::isKept).map(board -> efforts.score(board, effort.athleteId())).toList());
        });
    }
}
