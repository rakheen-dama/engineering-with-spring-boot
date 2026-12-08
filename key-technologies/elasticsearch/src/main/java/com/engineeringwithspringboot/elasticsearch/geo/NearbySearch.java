package com.engineeringwithspringboot.elasticsearch.geo;

import java.io.IOException;
import java.util.List;

/** Episode 8: restaurants within a radius of where the user is standing. */
public interface NearbySearch {

    String INDEX = "restaurants";

    void createIndex() throws IOException;

    void addAll(List<Restaurant> restaurants) throws IOException;

    /** Ids of restaurants within {@code km} kilometres of the point. */
    List<String> within(double lat, double lon, double km) throws IOException;
}
