package jp.junitfastrunner.engine;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Manages target project classpath loading (cp.txt + resources + target/classes),
 * fallback junit-platform-launcher resolution, and Maven cp.txt generation.
 */
public class ClasspathManager {

    private static final Pattern ENGINE_VERSION_PATTERN = Pattern.compile("junit-platform-engine-([0-9][^/\\\\]+?)\\.jar$");

    public static class ResolvedClasspath {
        private final List<Path> entries;
        private final Path fallbackLauncherJar;
        private final boolean cpTxtFound;

        public ResolvedClasspath(List<Path> entries, Path fallbackLauncherJar, boolean cpTxtFound) {
            this.entries = entries;
            this.fallbackLauncherJar = fallbackLauncherJar;
            this.cpTxtFound = cpTxtFound;
        }

        public List<Path> getEntries() { return entries; }
        public Path getFallbackLauncherJar() { return fallbackLauncherJar; }
        public boolean isCpTxtFound() { return cpTxtFound; }
    }

    public ResolvedClasspath resolve(Path projectDir) throws IOException {
        Set<Path> entries = new LinkedHashSet<>();

        // Project resource & compiled directories
        addIfExists(entries, projectDir.resolve("src").resolve("test").resolve("resources"));
        addIfExists(entries, projectDir.resolve("src").resolve("main").resolve("resources"));
        addIfExists(entries, projectDir.resolve("target").resolve("classes"));

        Path cpFile = projectDir.resolve("cp.txt");
        boolean cpTxtFound = Files.isRegularFile(cpFile);
        if (cpTxtFound) {
            String content = Files.readString(cpFile, StandardCharsets.UTF_8).trim();
            for (String token : splitClasspath(content)) {
                String trimmed = token.trim();
                if (!trimmed.isEmpty()) {
                    Path p = Path.of(trimmed);
                    if (Files.exists(p)) {
                        entries.add(p);
                    }
                }
            }
        }

        // Ensure junit-platform-launcher is available
        boolean hasLauncher = entries.stream()
                .map(p -> p.getFileName() != null ? p.getFileName().toString() : "")
                .anyMatch(name -> name.startsWith("junit-platform-launcher-") && name.endsWith(".jar"));

        Path fallbackLauncher = null;
        if (!hasLauncher) {
            fallbackLauncher = findOrExtractFallbackLauncher(entries);
            if (fallbackLauncher != null) {
                entries.add(fallbackLauncher);
            }
        }

        return new ResolvedClasspath(new ArrayList<>(entries), fallbackLauncher, cpTxtFound);
    }

    /**
     * Splits a classpath string supporting both Windows ';' and Unix ':' separators,
     * without breaking Windows drive letters like 'C:\path\to\a.jar'.
     */
    static List<String> splitClasspath(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String normalized = raw.replace("\r", "").replace("\n", "").trim();
        if (normalized.isEmpty()) {
            return List.of();
        }
        if (normalized.contains(";")) {
            return List.of(normalized.split(";"));
        }
        // Single Windows path like C:\foo\bar.jar has ':' only at index 1
        if (normalized.length() >= 3 && Character.isLetter(normalized.charAt(0))
                && normalized.charAt(1) == ':' && (normalized.charAt(2) == '\\' || normalized.charAt(2) == '/')) {
            return List.of(normalized);
        }
        return List.of(normalized.split(":"));
    }

    private static void addIfExists(Set<Path> entries, Path path) {
        if (Files.exists(path)) {
            entries.add(path);
        }
    }

    private static Path findOrExtractFallbackLauncher(Set<Path> entries) {
        // 1. Try exact version match in local ~/.m2/repository based on junit-platform-engine-<ver>.jar
        String engineVersion = null;
        for (Path p : entries) {
            Matcher m = ENGINE_VERSION_PATTERN.matcher(p.toString());
            if (m.find()) {
                engineVersion = m.group(1);
                break;
            }
        }
        if (engineVersion != null) {
            Path m2Launcher = Path.of(System.getProperty("user.home"), ".m2", "repository",
                    "org", "junit", "platform", "junit-platform-launcher", engineVersion,
                    "junit-platform-launcher-" + engineVersion + ".jar");
            if (Files.isRegularFile(m2Launcher)) {
                return m2Launcher;
            }
        }

        // 2. Fallback: extract bundled junit-platform-launcher.jar from runner resources
        try (InputStream is = ClasspathManager.class.getResourceAsStream("/META-INF/fallback-libs/junit-platform-launcher.jar")) {
            if (is != null) {
                Path cacheDir = Path.of(System.getProperty("user.home"), ".junit-fast-runner", "cache");
                Files.createDirectories(cacheDir);
                Path target = cacheDir.resolve("junit-platform-launcher.jar");
                Files.copy(is, target, StandardCopyOption.REPLACE_EXISTING);
                return target;
            }
        } catch (IOException ignored) {
            // Fall through
        }
        return null;
    }

    /**
     * Runs 'mvn dependency:build-classpath -Dmdep.outputFile=cp.txt' in projectDir.
     */
    public int generateClasspathFile(Path projectDir, Consumer<String> logConsumer) throws IOException, InterruptedException {
        boolean isWindows = System.getProperty("os.name", "").toLowerCase().contains("win");
        String mvnCmd = isWindows ? "mvn.cmd" : "mvn";

        ProcessBuilder pb = new ProcessBuilder(
                mvnCmd,
                "dependency:build-classpath",
                "-Dmdep.outputFile=cp.txt"
        );
        pb.directory(projectDir.toFile());
        pb.redirectErrorStream(true);

        logConsumer.accept("> " + String.join(" ", pb.command()) + " (in " + projectDir + ")");
        Process proc = pb.start();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                logConsumer.accept(line);
            }
        }
        int exitCode = proc.waitFor();
        if (exitCode == 0) {
            logConsumer.accept("cp.txt の生成が完了しました: " + projectDir.resolve("cp.txt"));
        } else {
            logConsumer.accept("cp.txt の生成に失敗しました (終了コード: " + exitCode + ")");
        }
        return exitCode;
    }
}
