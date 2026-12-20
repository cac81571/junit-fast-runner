package jp.junitfastrunner.engine;

import jp.junitfastrunner.model.TestExecutionEvent;
import jp.junitfastrunner.model.TestRunStatus;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Executes JUnit 5 tests inside a fresh, platform-parented URLClassLoader
 * so edited classes (including parent base classes) are always reloaded cleanly
 * and runner dependencies never clash with the target project's dependencies.
 */
public class IsolatedJUnitExecutor {

    private static final String BRIDGE_CLASS_NAME = "jp.junitfastrunner.bridge.JUnitBridge";

    public static class ExecutionOutput {
        private final long elapsedMs;
        private final List<TestExecutionEvent> events;
        private final String errorMessage;

        public ExecutionOutput(long elapsedMs, List<TestExecutionEvent> events, String errorMessage) {
            this.elapsedMs = elapsedMs;
            this.events = events;
            this.errorMessage = errorMessage;
        }

        public long getElapsedMs() { return elapsedMs; }
        public List<TestExecutionEvent> getEvents() { return events; }
        public String getErrorMessage() { return errorMessage; }
    }

    public ExecutionOutput execute(
            Path compiledClassesDir,
            List<Path> classpathEntries,
            String className,
            String methodName,
            Map<String, String> systemProperties,
            Consumer<String> logConsumer,
            Consumer<TestExecutionEvent> eventConsumer) {

        long startNs = System.nanoTime();
        List<URL> urls = new ArrayList<>();
        try {
            urls.add(compiledClassesDir.toUri().toURL());
            for (Path entry : classpathEntries) {
                urls.add(entry.toUri().toURL());
            }
        } catch (Exception e) {
            return new ExecutionOutput(0, List.of(), "クラスパスURLの構築に失敗しました: " + e.getMessage());
        }

        // Save & apply system properties
        Map<String, String> previousProps = new LinkedHashMap<>();
        if (systemProperties != null) {
            for (Map.Entry<String, String> entry : systemProperties.entrySet()) {
                previousProps.put(entry.getKey(), System.getProperty(entry.getKey()));
                System.setProperty(entry.getKey(), entry.getValue());
            }
        }

        PrintStream origOut = System.out;
        PrintStream origErr = System.err;
        ClassLoader origTCCL = Thread.currentThread().getContextClassLoader();

        LineStreamingOutputStream outStream = new LineStreamingOutputStream(logConsumer);
        LineStreamingOutputStream errStream = new LineStreamingOutputStream(logConsumer);
        PrintStream capturedOut = new PrintStream(outStream, true, StandardCharsets.UTF_8);
        PrintStream capturedErr = new PrintStream(errStream, true, StandardCharsets.UTF_8);

        List<TestExecutionEvent> events = new ArrayList<>();

        try (BridgeClassLoader testCl = new BridgeClassLoader(urls.toArray(new URL[0]))) {
            System.setOut(capturedOut);
            System.setErr(capturedErr);
            Thread.currentThread().setContextClassLoader(testCl);

            Class<?> bridgeClass = testCl.loadClass(BRIDGE_CLASS_NAME);
            Method execMethod = bridgeClass.getMethod("execute", String.class, String.class, Consumer.class);

            Consumer<Map<String, Object>> bridgeCallback = map -> {
                TestExecutionEvent ev = toEvent(map);
                events.add(ev);
                if (eventConsumer != null) {
                    eventConsumer.accept(ev);
                }
            };

            execMethod.invoke(null, className, methodName, bridgeCallback);
            capturedOut.flush();
            capturedErr.flush();
            outStream.flushRemaining();
            errStream.flushRemaining();

            long elapsed = (System.nanoTime() - startNs) / 1_000_000L;
            return new ExecutionOutput(elapsed, events, null);
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause() != null ? ite.getCause() : ite;
            long elapsed = (System.nanoTime() - startNs) / 1_000_000L;
            return new ExecutionOutput(elapsed, events, "テスト実行中に例外が発生しました: " + cause);
        } catch (Throwable t) {
            long elapsed = (System.nanoTime() - startNs) / 1_000_000L;
            return new ExecutionOutput(elapsed, events, "テストランナー起動エラー: " + t);
        } finally {
            Thread.currentThread().setContextClassLoader(origTCCL);
            System.setOut(origOut);
            System.setErr(origErr);
            // Restore previous system properties
            for (Map.Entry<String, String> entry : previousProps.entrySet()) {
                if (entry.getValue() == null) {
                    System.clearProperty(entry.getKey());
                } else {
                    System.setProperty(entry.getKey(), entry.getValue());
                }
            }
        }
    }

    private static TestExecutionEvent toEvent(Map<String, Object> map) {
        String cls = (String) map.getOrDefault("className", "");
        String method = (String) map.getOrDefault("methodName", "");
        String display = (String) map.getOrDefault("displayName", method);
        String statusStr = (String) map.getOrDefault("status", "FAILED");
        long elapsedMs = map.get("elapsedMs") instanceof Number n ? n.longValue() : 0L;
        String msg = (String) map.get("failureMessage");
        String stack = (String) map.get("stackTrace");

        TestRunStatus status = switch (statusStr) {
            case "PASSED" -> TestRunStatus.PASSED;
            case "SKIPPED" -> TestRunStatus.SKIPPED;
            default -> TestRunStatus.FAILED;
        };
        return new TestExecutionEvent(cls, method, display, status, elapsedMs, msg, stack);
    }

    /**
     * Parses a command-line style string like '-Dheadless=false -Dfoo="bar baz"' into key-value map.
     */
    public static Map<String, String> parseSystemProperties(String input) {
        Map<String, String> map = new LinkedHashMap<>();
        if (input == null || input.isBlank()) {
            return map;
        }
        List<String> tokens = splitShellLikeTokens(input);
        for (String tok : tokens) {
            String trimmed = tok.trim();
            if (trimmed.isEmpty()) continue;
            if (trimmed.startsWith("-D")) {
                trimmed = trimmed.substring(2);
            }
            int eq = trimmed.indexOf('=');
            if (eq > 0) {
                map.put(trimmed.substring(0, eq).trim(), trimmed.substring(eq + 1).trim());
            } else if (!trimmed.isEmpty()) {
                map.put(trimmed, "true");
            }
        }
        return map;
    }

    private static List<String> splitShellLikeTokens(String input) {
        List<String> tokens = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        char quoteChar = 0;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (inQuotes) {
                if (c == quoteChar) {
                    inQuotes = false;
                } else {
                    cur.append(c);
                }
            } else if (c == '"' || c == '\'') {
                inQuotes = true;
                quoteChar = c;
            } else if (Character.isWhitespace(c)) {
                if (!cur.isEmpty()) {
                    tokens.add(cur.toString());
                    cur.setLength(0);
                }
            } else {
                cur.append(c);
            }
        }
        if (!cur.isEmpty()) {
            tokens.add(cur.toString());
        }
        return tokens;
    }

    /**
     * Isolated URLClassLoader with PlatformClassLoader as parent.
     * Loads jp.junitfastrunner.bridge.* directly from the runner's own bytecode resources
     * so JUnitBridge executes inside this isolated classloader alongside the project's JUnit 5 jars.
     */
    static class BridgeClassLoader extends URLClassLoader {
        BridgeClassLoader(URL[] urls) {
            super(urls, ClassLoader.getPlatformClassLoader());
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            if (name.startsWith("jp.junitfastrunner.bridge.")) {
                String resourcePath = "/" + name.replace('.', '/') + ".class";
                try (InputStream is = IsolatedJUnitExecutor.class.getResourceAsStream(resourcePath)) {
                    if (is == null) {
                        throw new ClassNotFoundException("Bridge class resource not found: " + resourcePath);
                    }
                    byte[] bytes = is.readAllBytes();
                    return defineClass(name, bytes, 0, bytes.length);
                } catch (IOException e) {
                    throw new ClassNotFoundException("Failed to read bridge class: " + name, e);
                }
            }
            return super.findClass(name);
        }
    }

    /**
     * Buffers bytes and forwards complete UTF-8 lines to the log consumer in real time.
     */
    private static class LineStreamingOutputStream extends OutputStream {
        private final Consumer<String> consumer;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

        LineStreamingOutputStream(Consumer<String> consumer) {
            this.consumer = consumer;
        }

        @Override
        public synchronized void write(int b) {
            if (b == '\n') {
                flushBuffer();
            } else if (b != '\r') {
                buffer.write(b);
            }
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            for (int i = off; i < off + len; i++) {
                write(b[i]);
            }
        }

        synchronized void flushRemaining() {
            if (buffer.size() > 0) {
                flushBuffer();
            }
        }

        private void flushBuffer() {
            String line = buffer.toString(StandardCharsets.UTF_8);
            buffer.reset();
            if (consumer != null) {
                consumer.accept(line);
            }
        }
    }
}
