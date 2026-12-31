package com.engineeringwithspringboot.showcase.topk.toptitles.figures;

import com.engineeringwithspringboot.showcase.topk.toptitles.support.Refused;
import com.engineeringwithspringboot.showcase.topk.toptitles.support.Refused.Code;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * A title's page takes eleven lists of up to 1,000 titles, about a megabyte while it is put together: only a few are made at
 * once, first come, first served. Whoever would wait longer than a second is told to come again.
 */
@Component
class TitlePages {

    private static final int AT_ONCE = 16;
    private static final long WAIT_MILLIS = 1_000;

    private final Figures figures;
    private final Semaphore free = new Semaphore(AT_ONCE, true);

    TitlePages(Figures figures) {
        this.figures = figures;
    }

    TitleAnswer title(String titleId) {
        try {
            if (!free.tryAcquire(WAIT_MILLIS, TimeUnit.MILLISECONDS)) {
                throw new Refused(Code.BUSY);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Refused(Code.BUSY);
        }
        try {
            return figures.title(titleId);
        } finally {
            free.release();
        }
    }
}
