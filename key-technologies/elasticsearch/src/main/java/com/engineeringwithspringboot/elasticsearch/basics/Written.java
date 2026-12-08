package com.engineeringwithspringboot.elasticsearch.basics;

/** What Elasticsearch reports back for one write: where it went and which version it became. */
public record Written(String id, long version, long seqNo, long primaryTerm, int shardsTotal, int shardsSuccessful) {
}
