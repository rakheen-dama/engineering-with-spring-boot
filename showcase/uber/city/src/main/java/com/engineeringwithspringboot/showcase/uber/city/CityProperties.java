package com.engineeringwithspringboot.showcase.uber.city;

import java.net.URI;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The {@code city.*} part of city.yaml.
 *
 * @param kerblineUrl the public API, which the drivers' phones use like any phone
 * @param demo        whether its buttons and its own drivers are there; push and maps answer without them too
 */
@ConfigurationProperties("city")
public record CityProperties(URI kerblineUrl, boolean demo) {
}
