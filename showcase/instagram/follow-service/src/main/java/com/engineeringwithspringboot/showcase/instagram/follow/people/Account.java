package com.engineeringwithspringboot.showcase.instagram.follow.people;

/** @param popular their posts are fetched on reading, not copied into feeds; once so, always so */
record Account(String id, String name, long followers, long following, boolean popular) {
}
