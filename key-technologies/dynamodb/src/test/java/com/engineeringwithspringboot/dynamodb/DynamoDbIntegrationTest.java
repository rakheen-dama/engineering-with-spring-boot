package com.engineeringwithspringboot.dynamodb;

import java.lang.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/**
 * One shared context and one DynamoDB Local for every test. Tables are never emptied between tests: each test
 * writes under fresh partition keys (a new chat, user, event or video id), so what it reads back is its own.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, TestHooks.class})
public @interface DynamoDbIntegrationTest {
}
