package com.example;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SearchTest extends BaseTest {

    @ParameterizedTest
    @ValueSource(strings = {"Playwright", "JUnit5"})
    void searchKeyword(String keyword) {
        System.out.println("Searching keyword: " + keyword + " (" + envTag + ")");
        assertFalse(keyword.isBlank());
    }

    @Test
    void emptySearch() {
        System.out.println("Running emptySearch");
        assertTrue(true);
    }
}
