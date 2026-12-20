package jp.junitfastrunner.bridge;

import org.junit.platform.engine.DiscoverySelector;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.TestSource;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Loaded inside the isolated test URLClassLoader so JUnit Platform Launcher
 * uses only the target project's classes and dependencies.
 * Communicates with the host runner solely via JDK types (Map, List, String, Consumer).
 */
public class JUnitBridge {

    public static List<Map<String, Object>> execute(
            String className,
            String methodName,
            Consumer<Map<String, Object>> eventCallback) throws Exception {

        ClassLoader cl = Thread.currentThread().getContextClassLoader();
        Class<?> testClass = Class.forName(className, false, cl);

        DiscoverySelector selector;
        if (methodName != null && !methodName.isBlank()) {
            // Try exact method match without parameter types first; if overloaded or parameterized, find matching method
            selector = resolveMethodSelector(testClass, className, methodName);
        } else {
            selector = DiscoverySelectors.selectClass(testClass);
        }

        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(selector)
                .build();

        Launcher launcher = LauncherFactory.create();
        List<Map<String, Object>> results = new ArrayList<>();
        Map<String, Long> startTimes = new ConcurrentHashMap<>();

        TestExecutionListener listener = new TestExecutionListener() {
            @Override
            public void executionStarted(TestIdentifier testIdentifier) {
                if (testIdentifier.isTest()) {
                    startTimes.put(testIdentifier.getUniqueId(), System.nanoTime());
                }
            }

            @Override
            public void executionSkipped(TestIdentifier testIdentifier, String reason) {
                if (testIdentifier.isTest()) {
                    Map<String, Object> ev = buildEvent(testIdentifier, "SKIPPED", 0L, reason, null);
                    results.add(ev);
                    if (eventCallback != null) {
                        eventCallback.accept(ev);
                    }
                }
            }

            @Override
            public void executionFinished(TestIdentifier testIdentifier, TestExecutionResult result) {
                if (testIdentifier.isTest()) {
                    Long start = startTimes.remove(testIdentifier.getUniqueId());
                    long elapsedMs = start != null ? (System.nanoTime() - start) / 1_000_000L : 0L;
                    String status;
                    String message = null;
                    String stackTrace = null;

                    if (result.getStatus() == TestExecutionResult.Status.SUCCESSFUL) {
                        status = "PASSED";
                    } else if (result.getStatus() == TestExecutionResult.Status.ABORTED) {
                        status = "SKIPPED";
                        message = result.getThrowable().map(Throwable::getMessage).orElse("Aborted");
                    } else {
                        status = "FAILED";
                        Optional<Throwable> t = result.getThrowable();
                        if (t.isPresent()) {
                            Throwable ex = t.get();
                            message = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getName();
                            StringWriter sw = new StringWriter();
                            ex.printStackTrace(new PrintWriter(sw));
                            stackTrace = sw.toString();
                        }
                    }

                    Map<String, Object> ev = buildEvent(testIdentifier, status, elapsedMs, message, stackTrace);
                    results.add(ev);
                    if (eventCallback != null) {
                        eventCallback.accept(ev);
                    }
                } else if (result.getStatus() == TestExecutionResult.Status.FAILED) {
                    // Container-level failure (e.g. @BeforeAll / @AfterAll / class init error)
                    Optional<Throwable> t = result.getThrowable();
                    if (t.isPresent()) {
                        Throwable ex = t.get();
                        String message = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getName();
                        StringWriter sw = new StringWriter();
                        ex.printStackTrace(new PrintWriter(sw));
                        Map<String, Object> ev = buildEvent(testIdentifier, "FAILED", 0L,
                                "[Container] " + message, sw.toString());
                        results.add(ev);
                        if (eventCallback != null) {
                            eventCallback.accept(ev);
                        }
                    }
                }
            }
        };

        launcher.registerTestExecutionListeners(listener);
        launcher.execute(request);
        return results;
    }

    private static DiscoverySelector resolveMethodSelector(Class<?> testClass, String className, String methodName) {
        // Look up declared or inherited method by name to support @ParameterizedTest (which takes arguments)
        for (java.lang.reflect.Method m : testClass.getDeclaredMethods()) {
            if (m.getName().equals(methodName)) {
                return DiscoverySelectors.selectMethod(testClass, m);
            }
        }
        for (java.lang.reflect.Method m : testClass.getMethods()) {
            if (m.getName().equals(methodName)) {
                return DiscoverySelectors.selectMethod(testClass, m);
            }
        }
        return DiscoverySelectors.selectMethod(className, methodName);
    }

    private static Map<String, Object> buildEvent(
            TestIdentifier id, String status, long elapsedMs, String message, String stackTrace) {
        String cls = "";
        String method = "";
        Optional<TestSource> sourceOpt = id.getSource();
        if (sourceOpt.isPresent()) {
            TestSource src = sourceOpt.get();
            if (src instanceof MethodSource ms) {
                cls = ms.getClassName();
                method = ms.getMethodName();
            } else if (src instanceof ClassSource cs) {
                cls = cs.getClassName();
            }
        }
        Map<String, Object> map = new HashMap<>();
        map.put("className", cls);
        map.put("methodName", method);
        map.put("displayName", id.getDisplayName());
        map.put("status", status);
        map.put("elapsedMs", elapsedMs);
        map.put("failureMessage", message);
        map.put("stackTrace", stackTrace);
        return map;
    }
}
