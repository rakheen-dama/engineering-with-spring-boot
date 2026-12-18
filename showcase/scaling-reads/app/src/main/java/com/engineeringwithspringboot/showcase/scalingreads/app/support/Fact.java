package com.engineeringwithspringboot.showcase.scalingreads.app.support;

/** Something the backend did for this request, said on purpose for the UI's "Behind the scenes" panel. */
public record Fact(String key, String text) {
}
