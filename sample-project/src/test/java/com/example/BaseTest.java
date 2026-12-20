package com.example;

import org.junit.jupiter.api.BeforeEach;

/**
 * Abstract base test class simulating shared Playwright / CDP setup.
 */
public abstract class BaseTest {
    protected String envTag;

    @BeforeEach
    void setUpBase() {
        envTag = baseGreeting();
        System.out.println("[BaseTest] setUpBase on thread=" + Thread.currentThread().getName() + ", tag=" + envTag);
    }

    protected String baseGreeting() {
        return "BASE_V1";
    }
}
