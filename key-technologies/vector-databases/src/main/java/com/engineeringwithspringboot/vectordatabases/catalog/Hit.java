package com.engineeringwithspringboot.vectordatabases.catalog;

/** One catalogue item a search returned. */
public record Hit(int id, String kind, String code, String name) {
}
