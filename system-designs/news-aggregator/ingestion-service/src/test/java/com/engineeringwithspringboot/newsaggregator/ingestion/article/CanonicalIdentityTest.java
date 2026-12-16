package com.engineeringwithspringboot.newsaggregator.ingestion.article;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The clean link: tracking parameters and fragment gone, scheme and host in lower case, the rest as given. */
class CanonicalIdentityTest {

    @Test
    void dropsTrackingParametersAndTheFragment() {
        assertThat(CanonicalIdentity.clean("HTTPS://News.Example.com/Story?id=7&utm_source=rss&fbclid=x#top"))
                .isEqualTo("https://news.example.com/Story?id=7");
    }

    @Test
    void keepsUserInfoAndPortAsGiven() {
        assertThat(CanonicalIdentity.clean("https://Reader:Secret@News.Example.com:8443/story"))
                .isEqualTo("https://Reader:Secret@news.example.com:8443/story");
    }
}
