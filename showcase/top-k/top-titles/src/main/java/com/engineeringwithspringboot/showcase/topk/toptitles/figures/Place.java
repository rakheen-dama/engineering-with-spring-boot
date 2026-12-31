package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import com.engineeringwithspringboot.showcase.topk.toptitles.snapshots.Snapshot.Listed;
import java.util.List;

/** Where a title stands in a list. */
record Place(Integer rank, Long loans) {

    /** A list with this many titles was cut: whoever isn't in it may have been lent all the same. */
    private static final int CUT_AT = 1_000;

    static Place of(String titleId, List<Listed> titles) {
        for (int i = 0; i < titles.size(); i++) {
            if (titles.get(i).titleId().equals(titleId)) {
                return new Place(i + 1, titles.get(i).loans());
            }
        }
        return new Place(null, titles.size() < CUT_AT ? 0L : null);
    }
}
