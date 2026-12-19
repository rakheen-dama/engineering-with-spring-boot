package com.engineeringwithspringboot.strava.phone;

import com.engineeringwithspringboot.strava.phone.live.BackgroundChannel;
import com.engineeringwithspringboot.strava.phone.live.LiveChannel;
import com.engineeringwithspringboot.strava.phone.recording.JournalRecorder;
import com.engineeringwithspringboot.strava.phone.recording.MemoryRecorder;
import com.engineeringwithspringboot.strava.phone.recording.OnlineRecorder;
import com.engineeringwithspringboot.strava.phone.recording.Recorder;
import com.engineeringwithspringboot.strava.phone.sync.AppendProtocol;
import com.engineeringwithspringboot.strava.phone.sync.IdempotentProtocol;
import com.engineeringwithspringboot.strava.phone.sync.Network;
import com.engineeringwithspringboot.strava.phone.sync.Protocol;
import com.engineeringwithspringboot.strava.phone.viewer.BufferedPlayback;
import com.engineeringwithspringboot.strava.phone.viewer.LatestPlayback;
import com.engineeringwithspringboot.strava.phone.viewer.Playback;
import java.util.function.Supplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The episodes' options, each chosen by one property (PhoneProperties). */
@Configuration
class Options {

    @Bean
    Protocol protocol(PhoneProperties properties, Network network) {
        return switch (properties.sync()) {
            case APPEND -> new AppendProtocol(network);
            case IDEMPOTENT -> new IdempotentProtocol(network);
        };
    }

    @Bean
    Recorder recorder(PhoneProperties properties, Network network) {
        return switch (properties.recording()) {
            case ONLINE -> new OnlineRecorder(new AppendProtocol(network));
            case MEMORY -> new MemoryRecorder();
            case JOURNAL -> new JournalRecorder(properties.storageDir(), properties.journalInterval());
        };
    }

    @Bean
    Players players(PhoneProperties properties) {
        Supplier<Playback> screen = switch (properties.playback()) {
            case LATEST -> LatestPlayback::new;
            case BUFFERED -> () -> new BufferedPlayback(properties.playbackDelay());
        };
        return screen::get;
    }

    @Bean
    @ConditionalOnMissingBean
    LiveChannel liveChannel() {
        return new BackgroundChannel();
    }
}
