package com.engineeringwithspringboot.showcase.topk.loancounter.shards;

/** Something that trying again doesn't mend: a setting that doesn't fit the data. A service that finds it at its start doesn't start. */
public final class CannotCount extends RuntimeException {

    public CannotCount(String why) {
        super(why);
    }
}
