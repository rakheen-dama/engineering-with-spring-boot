package com.engineeringwithspringboot.showcase.topk.desks.handingin;

import com.engineeringwithspringboot.showcase.topk.desks.OnlyInTheDemo;
import com.engineeringwithspringboot.showcase.topk.desks.books.Reach;
import java.time.Duration;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.stereotype.Component;

/**
 * What the buttons have switched: the line, the van, and how many answers are to get lost. The desks wait here, for the line
 * to come back or for their next try.
 */
@OnlyInTheDemo
@Component
public class Switches {

    static final int MOST_LOST = 100;

    /** How things stand. */
    public record State(Reach reach, int answersToLose) {
    }

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private boolean lineCut;
    private boolean vanAway;
    private int answersToLose;
    private int linesBack;                      // how often the line came back, and the van
    private int vansBack;
    private boolean closed;

    public State state() {
        lock.lock();
        try {
            return new State(new Reach(lineCut, vanAway), answersToLose);
        } finally {
            lock.unlock();
        }
    }

    void line(boolean cut) {
        change(() -> {
            linesBack += lineCut && !cut ? 1 : 0;
            lineCut = cut;
        });
    }

    void van(boolean outOfReach) {
        change(() -> {
            vansBack += vanAway && !outOfReach ? 1 : 0;
            vanAway = outOfReach;
        });
    }

    void loseAnswers(int more) {
        change(() -> answersToLose = Math.min(MOST_LOST, answersToLose + more));
    }

    /** Whether the answer that has just come gets lost. */
    boolean losesThisOne() {
        lock.lock();
        try {
            if (answersToLose == 0) {
                return false;
            }
            answersToLose--;
            return true;
        } finally {
            lock.unlock();
        }
    }

    void close() {
        change(() -> closed = true);
    }

    boolean closed() {
        lock.lock();
        try {
            return closed;
        } finally {
            lock.unlock();
        }
    }

    /** Until this desk can send, or everything closes. */
    void awaitReach(String deskId) throws InterruptedException {
        lock.lockInterruptibly();
        try {
            while (!closed && !new Reach(lineCut, vanAway).reaches(deskId)) {
                changed.await();
            }
        } finally {
            lock.unlock();
        }
    }

    /** This long, or until the line (for the van: or the van) comes back: then everybody goes at once. */
    void pause(String deskId, Duration most) throws InterruptedException {
        lock.lockInterruptibly();
        try {
            int before = returns(deskId);
            long left = most.toNanos();
            while (!closed && left > 0 && returns(deskId) == before) {
                left = changed.awaitNanos(left);
            }
        } finally {
            lock.unlock();
        }
    }

    private int returns(String deskId) {
        return linesBack + (deskId.equals(Reach.VAN) ? vansBack : 0);
    }

    private void change(Runnable what) {
        lock.lock();
        try {
            what.run();
            changed.signalAll();
        } finally {
            lock.unlock();
        }
    }
}
