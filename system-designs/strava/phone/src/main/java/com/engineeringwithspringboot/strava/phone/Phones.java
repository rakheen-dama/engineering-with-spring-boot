package com.engineeringwithspringboot.strava.phone;

import com.engineeringwithspringboot.strava.phone.live.LiveSender;
import com.engineeringwithspringboot.strava.phone.recording.Recorder;
import com.engineeringwithspringboot.strava.phone.sync.Network;
import com.engineeringwithspringboot.strava.phone.sync.Uploader;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Every athlete's phone. */
@Component
public class Phones {

    private final Map<String, Phone> phones = new ConcurrentHashMap<>();
    private final Recorder recorder;
    private final Uploader uploader;
    private final LiveSender live;
    private final Network network;
    private final PhoneProperties properties;

    Phones(Recorder recorder, Uploader uploader, LiveSender live, Network network, PhoneProperties properties) {
        this.recorder = recorder;
        this.uploader = uploader;
        this.live = live;
        this.network = network;
        this.properties = properties;
    }

    public Phone of(String athleteId) {
        if (!athleteId.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new IllegalArgumentException("an athlete id is 1-64 letters, digits, - or _");
        }
        return phones.computeIfAbsent(athleteId, id -> {
            var phone = new Phone(id, recorder, uploader, live, network);
            phone.reopen();                                  // the app was opened: is there anything from last time?
            return phone;
        });
    }

    public Collection<Phone> all() {
        return phones.values();
    }

    /** The app's background sync. */
    @Scheduled(fixedDelayString = "${phone.sync-interval}")
    void syncInBackground() {
        if (properties.autoSync()) {
            phones.values().stream().filter(p -> p.unsaved() > 0 && p.online()).forEach(Phone::sync);
        }
    }
}
