package com.engineeringwithspringboot.datamodeling.web;

/** The thing a request names doesn't exist (a product, an order, a listing). Answered with 404. */
public class NotFound extends RuntimeException {

    public NotFound(String message) {
        super(message);
    }
}
