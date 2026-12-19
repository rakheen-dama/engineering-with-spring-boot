package com.engineeringwithspringboot.showcase.youtube.video.clips;

import com.engineeringwithspringboot.showcase.youtube.video.people.Person;
import com.engineeringwithspringboot.showcase.youtube.video.support.Fact;
import com.engineeringwithspringboot.showcase.youtube.video.uploads.Parts;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Clips as the API shows them. */
@Component
public class Views {

    private final Clips clips;
    private final ClipReader reader;
    private final Addresses addresses;
    private final JsonMapper json;

    Views(Clips clips, ClipReader reader, Addresses addresses, JsonMapper json) {
        this.clips = clips;
        this.reader = reader;
        this.addresses = addresses;
        this.json = json;
    }

    public ClipCard card(Clip clip) {
        return new ClipCard(clip.id(), clip.title(), clip.summary(), clip.bench(), clip.lengthSeconds(), addresses.still(clip),
                clip.readyAt());
    }

    /** One clip, with what happened behind the scenes. */
    ClipView one(Person person, ClipReader.Found found) {
        var clip = found.clip();
        var facts = new ArrayList<>(List.of(found.fact()));
        boolean own = clip.maker().equals(person.id());
        if (own && clip.status() != Status.UNFINISHED) {
            facts.add(straightToStorage(clip));
        }
        int reported = clip.status() == Status.UNFINISHED ? reported(List.of(clip)).getOrDefault(clip.id(), 0) : 0;
        return view(clip, own, reported, facts);
    }

    /** A maker's own clips. */
    public List<ClipView> own(List<Clip> own) {
        var reported = reported(own);
        return own.stream().map(clip -> view(clip, true, reported.getOrDefault(clip.id(), 0), List.of())).toList();
    }

    /** The file went past us: what our services had to do for it. */
    public static Fact straightToStorage(Clip clip) {
        return new Fact("straight-to-storage", "%s went straight to storage; our services handled %d small requests"
                .formatted(size(clip.sizeBytes()), clip.requests()));
    }

    private static String size(long bytes) {
        return bytes < 100_000 ? bytes + " bytes" : String.format(Locale.ROOT, "%.1f MB", bytes / 1e6);
    }

    private Map<UUID, Integer> reported(List<Clip> list) {
        return clips.partsReported(list.stream().filter(c -> c.status() == Status.UNFINISHED).map(Clip::id).toList());
    }

    private ClipView view(Clip clip, boolean own, int reported, List<Fact> facts) {
        var processing = own ? reader.processing(clip) : null;
        return new ClipView(clip.id(), clip.title(), clip.summary(), clip.bench(), clip.status(),
                own ? clip.sizeBytes() : null, clip.createdAt(), clip.uploadedAt(), clip.readyAt(), clip.lengthSeconds(),
                clip.isReady() ? addresses.still(clip) : null,
                clip.status() == Status.UNFINISHED ? new ClipView.Progress(Parts.count(clip.sizeBytes()), reported) : null,
                clip.refusal(), processing == null ? null : json.readValue(processing, Processing.class), clip.version(), facts);
    }
}
