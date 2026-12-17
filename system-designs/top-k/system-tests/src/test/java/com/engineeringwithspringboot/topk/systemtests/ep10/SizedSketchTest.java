package com.engineeringwithspringboot.topk.systemtests.ep10;

/**
 * Error 0.01% of the views (20,000 counters a row, 10 rows of 8-byte counters: 1.6 MB a sketch), so an estimate is at
 * most 6 views high here, far less than the gaps between the top videos.
 */
class SizedSketchTest extends SketchContract {

    @Override
    double error() {
        return 0.0001;
    }
}
