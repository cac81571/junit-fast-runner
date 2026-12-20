package jp.junitfastrunner;

import jp.junitfastrunner.engine.ClasspathManager;
import jp.junitfastrunner.engine.IsolatedJUnitExecutor;
import jp.junitfastrunner.engine.RunnerEngine;
import jp.junitfastrunner.engine.TestSourceScanner;
import jp.junitfastrunner.model.RunResult;
import jp.junitfastrunner.model.TestClassInfo;
import jp.junitfastrunner.model.TestExecutionEvent;
import jp.junitfastrunner.model.TestRunStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class RunnerEngineIntegrationTest {

    @Test
    void testSystemPropertyParser() {
        Map<String, String> props = IsolatedJUnitExecutor.parseSystemProperties(
                "-Dheadless=false -DcdpUrl=http://127.0.0.1:9222 -Dlabel=\"hello world\" -DflagOnly");
        assertEquals("false", props.get("headless"));
        assertEquals("http://127.0.0.1:9222", props.get("cdpUrl"));
        assertEquals("hello world", props.get("label"));
        assertEquals("true", props.get("flagOnly"));
    }

    @Test
    void testEndToEndDiscoveryRunAndHotReload(@TempDir Path tempDir) throws Exception {
        Path sampleSrc = Path.of("sample-project").toAbsolutePath();
        assertTrue(Files.isDirectory(sampleSrc), "sample-project must exist");
        assertTrue(Files.isRegularFile(sampleSrc.resolve("cp.txt")),
                "sample-project/cp.txt must be generated before running integration test");

        // Copy sample-project into tempDir so we can freely edit files without dirtying sample-project
        Path projectCopy = tempDir.resolve("sample-copy");
        copyDirectory(sampleSrc, projectCopy);

        RunnerEngine engine = new RunnerEngine();
        try {
            // 1. Discover classes & methods
            List<TestClassInfo> classes = engine.scanTests(projectCopy);
            assertEquals(2, classes.size(), "BaseTest is abstract and must be skipped; LoginTest and SearchTest expected");
            TestClassInfo loginInfo = classes.stream()
                    .filter(c -> c.getFqcn().equals("com.example.LoginTest"))
                    .findFirst().orElseThrow();
            assertEquals(List.of("loginSuccess", "loginWithSystemProperty", "loginExpectedFailure"),
                    loginInfo.getMethods().stream().map(m -> m.getMethodName()).toList());

            TestClassInfo searchInfo = classes.stream()
                    .filter(c -> c.getFqcn().equals("com.example.SearchTest"))
                    .findFirst().orElseThrow();
            assertEquals(List.of("searchKeyword", "emptySearch"),
                    searchInfo.getMethods().stream().map(m -> m.getMethodName()).toList());

            // 2. Run single method (1st run: full compile)
            List<String> logs1 = new ArrayList<>();
            RunResult singleRes = engine.runSync(
                    new RunnerEngine.RunRequest(projectCopy, "com.example.LoginTest", "loginSuccess", false, ""),
                    new RunnerEngine.RunCallbacks() {
                        @Override public void onLogLine(String line) { logs1.add(line); }
                    });

            assertTrue(singleRes.isCompileSuccess());
            assertEquals(1, singleRes.getPassedCount());
            assertEquals(0, singleRes.getFailedCount());
            assertTrue(logs1.stream().anyMatch(l -> l.contains("loginSuccess running: BASE_V1")));

            // 3. Run @ParameterizedTest single method
            RunResult paramRes = engine.runSync(
                    new RunnerEngine.RunRequest(projectCopy, "com.example.SearchTest", "searchKeyword", false, ""),
                    null);
            assertTrue(paramRes.isCompileSuccess());
            assertEquals(0, paramRes.getCompiledFileCount(), "No files changed, should skip javac");
            assertEquals(2, paramRes.getPassedCount(), "@ParameterizedTest should execute both values");
            assertEquals(0, paramRes.getFailedCount());

            // 4. Run full class with -Dheadless=false and verify pass/fail + stack trace + prop restoration
            assertNull(System.getProperty("headless"));
            List<String> logsClass = new ArrayList<>();
            RunResult classRes = engine.runSync(
                    new RunnerEngine.RunRequest(projectCopy, "com.example.LoginTest", null, false, "-Dheadless=false"),
                    new RunnerEngine.RunCallbacks() {
                        @Override public void onLogLine(String line) { logsClass.add(line); }
                    });
            assertNull(System.getProperty("headless"), "System property must be restored after test run");
            assertEquals(2, classRes.getPassedCount());
            assertEquals(1, classRes.getFailedCount());
            assertTrue(logsClass.stream().anyMatch(l -> l.contains("headless=false")));
            TestExecutionEvent failedEv = classRes.getEvents().stream()
                    .filter(e -> e.getStatus() == TestRunStatus.FAILED).findFirst().orElseThrow();
            assertEquals("loginExpectedFailure", failedEv.getMethodName());
            assertNotNull(failedEv.getStackTrace());
            assertTrue(failedEv.getStackTrace().contains("LoginTest.loginExpectedFailure"));

            // 5. Edit BOTH BaseTest.java and LoginTest.java and re-run WITHOUT restarting JVM
            Thread.sleep(50); // ensure mtime changes
            Path baseFile = projectCopy.resolve("src/test/java/com/example/BaseTest.java");
            Path loginFile = projectCopy.resolve("src/test/java/com/example/LoginTest.java");
            Files.writeString(baseFile, Files.readString(baseFile, StandardCharsets.UTF_8)
                    .replace("BASE_V1", "BASE_V2"), StandardCharsets.UTF_8);
            Files.writeString(loginFile, Files.readString(loginFile, StandardCharsets.UTF_8)
                    .replace("BASE_V1", "BASE_V2")
                    .replace("LOGIN_V1", "LOGIN_V2"), StandardCharsets.UTF_8);

            List<String> logs2 = new ArrayList<>();
            RunResult editedRes = engine.runSync(
                    new RunnerEngine.RunRequest(projectCopy, "com.example.LoginTest", "loginSuccess", false, ""),
                    new RunnerEngine.RunCallbacks() {
                        @Override public void onLogLine(String line) { logs2.add(line); }
                    });

            assertTrue(editedRes.isCompileSuccess());
            assertEquals(2, editedRes.getCompiledFileCount(), "Only the 2 edited files should be recompiled");
            assertEquals(1, editedRes.getPassedCount());
            assertEquals(0, editedRes.getFailedCount());
            assertTrue(logs2.stream().anyMatch(l -> l.contains("loginSuccess running: BASE_V2")),
                    "Edited BaseTest & LoginTest must be reloaded immediately via fresh URLClassLoader");

            System.out.println(String.format(
                    "[TIMING] 1st run (full compile): compile=%dms (%d files), exec=%dms | 2nd run (incremental after edit): compile=%dms (%d files), exec=%dms",
                    singleRes.getCompileTimeMs(), singleRes.getCompiledFileCount(), singleRes.getExecutionTimeMs(),
                    editedRes.getCompileTimeMs(), editedRes.getCompiledFileCount(), editedRes.getExecutionTimeMs()));
        } finally {
            engine.shutdown();
        }
    }

    private static void copyDirectory(Path src, Path dst) throws IOException {
        try (Stream<Path> walk = Files.walk(src)) {
            for (Path p : walk.toList()) {
                Path rel = src.relativize(p);
                // skip target dir if present
                if (rel.getNameCount() > 0 && rel.getName(0).toString().equals("target")) {
                    continue;
                }
                Path target = dst.resolve(rel);
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(p, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }
}
