package com.engineeringwithspringboot.blobstorage;

import org.springframework.boot.SpringApplication;

public class TestBlobStorageApplication {

    public static void main(String[] args) {
        SpringApplication.from(BlobStorageApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(args);
    }
}
