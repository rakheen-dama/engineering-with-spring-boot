package com.engineeringwithspringboot.blobstorage;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class BlobStorageApplication {

    public static void main(String[] args) {
        SpringApplication.run(BlobStorageApplication.class, args);
    }
}
