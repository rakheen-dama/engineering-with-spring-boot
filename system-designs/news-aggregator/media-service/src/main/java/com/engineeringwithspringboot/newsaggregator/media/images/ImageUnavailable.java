package com.engineeringwithspringboot.newsaggregator.media.images;

/**
 * An image that can't be turned into thumbnails: its host didn't give it to us (after every attempt), or it isn't
 * an image we can read. Final for that image; anything else that goes wrong is retried.
 */
public class ImageUnavailable extends RuntimeException {

    public ImageUnavailable(String message, Throwable cause) {
        super(message, cause);
    }
}
