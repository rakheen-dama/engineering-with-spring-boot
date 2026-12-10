package com.engineeringwithspringboot.datamodeling.race;

/**
 * Called by an option just before it writes. In the app it does nothing. Tests replace it to hold a write
 * while another request runs, so a race that happens now and then in production happens on every run.
 */
public interface WriteGate {

    void beforeWrite(String operation);
}
