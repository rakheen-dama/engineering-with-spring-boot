package com.engineeringwithspringboot.showcase.topk.loancounter.publishing;

import com.engineeringwithspringboot.showcase.topk.loancounter.CounterProperties;
import com.engineeringwithspringboot.showcase.topk.loancounter.counting.Additions;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.CannotCount;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Shard;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.ShardPreparation;
import com.engineeringwithspringboot.showcase.topk.loancounter.shards.Sql;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.Kind;
import com.engineeringwithspringboot.showcase.topk.loancounter.windows.NetworkTime;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * What the network had lent before Dueslip: a file with a total per title, taken into <i>ever</i> once, each title on its own shard
 * (contracts/counting.md, "Opening figures").
 */
@Component
class OpeningFigures implements ShardPreparation {

    private static final String HEADER = "titleId,loans";
    private static final Pattern LINE = Pattern.compile("([A-Za-z0-9][A-Za-z0-9_.:-]{0,63}),([1-9][0-9]{0,11})");
    private static final String TAKEN = "SELECT EXISTS (SELECT FROM imports WHERE name = 'opening')";

    private final String file;
    private final InstantSource clock;

    OpeningFigures(CounterProperties properties, InstantSource clock) {
        this.file = properties.openingFigures() == null ? "" : properties.openingFigures().strip();
        this.clock = clock;
    }

    @Override
    public void prepare(Shard shard) {
        if (file.isEmpty() || shard.db().sql(TAKEN).query(Boolean.class).single()) {
            return;
        }
        var here = new HashMap<>(read());
        here.keySet().removeIf(title -> !shard.holds(title));
        shard.write(minute -> {
            var db = shard.db();
            if (!db.sql(TAKEN).query(Boolean.class).single()) {           // another instance that has just started, too
                Additions.ever(db, here);
                long loans = here.values().stream().mapToLong(Long::longValue).sum();
                Additions.totals(db, Map.of(new Additions.Total(Kind.EVER, NetworkTime.EVER), new Additions.Sum(loans, 0)));
                db.sql("INSERT INTO imports (name, imported_at) VALUES ('opening', ?)").param(Sql.at(clock.instant())).update();
            }
            return null;
        });
    }

    /** All of it, before any of it is written. */
    private Map<String, Long> read() {
        var loans = new HashMap<String, Long>();
        var lines = lines();
        if (lines.isEmpty() || !lines.getFirst().equals(HEADER)) {
            throw refused("its first line isn't " + HEADER);
        }
        for (int i = 1; i < lines.size(); i++) {
            var line = LINE.matcher(lines.get(i));
            if (!line.matches()) {
                throw refused("line " + (i + 1) + " isn't a title's id and a whole number of loans from 1 up");
            }
            if (loans.put(line.group(1), Long.valueOf(line.group(2))) != null) {
                throw refused("line " + (i + 1) + " has a title that was there before");
            }
        }
        if (loans.isEmpty()) {
            throw refused("it has no titles");
        }
        return loans;
    }

    private List<String> lines() {
        try {
            return Files.readAllLines(Path.of(file));
        } catch (NoSuchFileException e) {
            throw refused("there is no such file");
        } catch (CharacterCodingException e) {
            throw refused("it isn't UTF-8 text");
        } catch (IOException e) {
            throw refused(Files.isDirectory(Path.of(file)) ? "it is a folder" : "it can't be read (" + e.getClass().getSimpleName() + ")");
        }
    }

    private CannotCount refused(String why) {
        return new CannotCount("OPENING_FIGURES, " + file + ": " + why);
    }
}
