package com.engineeringwithspringboot.elasticsearch.mapping;

import java.io.IOException;
import java.util.List;

/** Episode 2: the same listings, indexed with two different mappings. */
public interface ListingIndex {

    String INDEX = "listings";

    void createIndex() throws IOException;

    /** One {@code _bulk} request. Throws {@link RejectedListings} if Elasticsearch refuses any document. */
    void addAll(List<Listing> listings) throws IOException;

    /** Ids of listings whose author is exactly this name. */
    List<String> byAuthor(String exactAuthor) throws IOException;

    /** Ids of listings with this seller attribute. */
    List<String> byAttribute(String key, String value) throws IOException;
}
