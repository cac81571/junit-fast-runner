package jp.junitfastrunner.ui;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Persists user settings (last project directory, system properties) to ~/.junit-fast-runner.properties.
 */
public class UserPreferences {
    private static final String KEY_PROJECT_DIR = "projectDir";
    private static final String KEY_SYS_PROPS = "systemProperties";

    private final Path filePath;
    private final Properties props = new Properties();

    public UserPreferences() {
        this.filePath = Path.of(System.getProperty("user.home"), ".junit-fast-runner.properties");
        load();
    }

    private void load() {
        if (Files.isRegularFile(filePath)) {
            try (InputStream is = Files.newInputStream(filePath)) {
                props.load(is);
            } catch (IOException ignored) {
            }
        }
    }

    public void save() {
        try (OutputStream os = Files.newOutputStream(filePath)) {
            props.store(os, "JUnit Fast Runner settings");
        } catch (IOException ignored) {
        }
    }

    public String getLastProjectDir() {
        return props.getProperty(KEY_PROJECT_DIR, "");
    }

    public void setLastProjectDir(String dir) {
        props.setProperty(KEY_PROJECT_DIR, dir == null ? "" : dir);
        save();
    }

    public String getLastSystemProperties() {
        return props.getProperty(KEY_SYS_PROPS, "");
    }

    public void setLastSystemProperties(String sysProps) {
        props.setProperty(KEY_SYS_PROPS, sysProps == null ? "" : sysProps);
        save();
    }
}
