package com.engineeringwithspringboot.showcase.topk.desks.comparison;

import com.engineeringwithspringboot.showcase.topk.desks.comparison.Comparison.Differing;
import com.engineeringwithspringboot.showcase.topk.desks.comparison.Comparison.Window;
import com.engineeringwithspringboot.showcase.topk.desks.handingin.Dueslip.Board;
import java.util.ArrayList;
import java.util.Map;

/** One window of the books against the board's, title by title (contracts/stand-in.md, "Comparing the books"). */
final class TitleByTitle {

    /** What a board lists at most: with fewer on it, a title that isn't there was lent by nobody. */
    static final int LISTED = 1_000;
    private static final int SHOWN = 20;

    private TitleByTitle() {
    }

    /**
     * @param before   every title there is, with what it had in this window before the desks began
     * @param handedIn the desks' loans with a 202 in the board's own bounds; a title without any isn't in it
     */
    static Window compare(String window, Map<String, Long> before, Map<String, Long> handedIn, Board board) {
        boolean listsAll = board.loans().size() < LISTED;
        int notListed = 0;
        long ours = 0;
        long theirs = 0;
        var differing = new ArrayList<Differing>();
        for (var title : before.entrySet()) {
            var counted = board.loans().get(title.getKey());
            if (counted == null && !listsAll) {
                notListed++;
                continue;
            }
            long lent = title.getValue() + handedIn.getOrDefault(title.getKey(), 0L);
            long onBoard = counted == null ? 0 : counted;
            ours += lent;
            theirs += onBoard;
            if (lent != onBoard) {
                differing.add(new Differing(title.getKey(), lent, onBoard));
            }
        }
        return new Window(window, before.size() - notListed, notListed, ours, theirs, differing.size(),
                differing.stream().limit(SHOWN).toList());
    }
}
