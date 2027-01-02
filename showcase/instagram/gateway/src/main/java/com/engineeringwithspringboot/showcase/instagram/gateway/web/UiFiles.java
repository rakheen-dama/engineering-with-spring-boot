package com.engineeringwithspringboot.showcase.instagram.gateway.web;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Set;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.util.DigestUtils;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

/**
 * The UI, built into this jar. Its screens have addresses of their own ({@code /drafts}) that only its
 * script knows, so a path that isn't a file gets the page. Files under {@code /assets} have their content's hash in the
 * name and are kept for good; everything else is asked for again each time: a browser that kept an old page would go on
 * opening the old app. Whether it still has the right one is told by the content, never by the date: in the image every file has the same one, whatever the build.
 */
@Configuration(proxyBeanMethods = false)
class UiFiles implements WebMvcConfigurer {

    private static final String FILES = "classpath:/static/";

    /** Never a screen: a 404 here must read as one. */
    private static final Set<String> NOT_SCREENS =
            Set.of("api", "v3", "actuator", "assets", "swagger-ui", "webjars");

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/assets/**").addResourceLocations(FILES + "assets/")
                .setCacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable())
                .setUseLastModified(false);
        registry.addResourceHandler("/**").addResourceLocations(FILES)
                .setCacheControl(CacheControl.noCache())
                .setUseLastModified(false).setEtagGenerator(UiFiles::hash)
                // Not cached: the cache has no bound, and every made-up address of a screen would stay in it.
                .resourceChain(false).addResolver(new Screens());
    }

    /** Before Spring Boot's own: that one answers a bare 406, without a code, to whoever doesn't say that they accept HTML. */
    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        registry.addViewController("/").setViewName("forward:/index.html");
    }

    private static String hash(Resource file) {
        try {
            return DigestUtils.md5DigestAsHex(file.getContentAsByteArray());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final class Screens extends PathResourceResolver {

        @Override
        protected Resource getResource(String path, Resource location) throws IOException {
            var file = super.getResource(path, location);
            if (file != null) {
                return file;
            }
            var segments = path.split("/");
            var isScreen = !NOT_SCREENS.contains(segments[0]) && !segments[segments.length - 1].contains(".");
            return isScreen ? super.getResource("index.html", location) : null;
        }
    }
}
