package com.example;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class LoginTest extends BaseTest {

    // @Test
    // void commentedOutTestShouldBeIgnored() {}

    @Test
    @DisplayName("正常ログインテスト")
    void loginSuccess() {
        String fake = "@Test void fakeInString() {}";
        System.out.println("loginSuccess running: " + envTag + " (" + fake.length() + ")");
        assertEquals("BASE_V1", envTag);
        assertEquals("LOGIN_V1", currentLoginVersion());
    }

    @Test
    void loginWithSystemProperty() {
        String headless = System.getProperty("headless", "true");
        System.out.println("headless=" + headless);
        assertTrue(headless.equals("true") || headless.equals("false"));
    }

    @Test
    void loginExpectedFailure() {
        System.out.println("About to fail intentionally...");
        assertEquals("ダッシュボード", "ログイン画面", "ログイン後の画面タイトルが一致しません");
    }

    protected String currentLoginVersion() {
        return "LOGIN_V1";
    }
}
