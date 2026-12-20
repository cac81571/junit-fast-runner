package jp.junitfastrunner.engine;

import jp.junitfastrunner.model.RunResult;
import jp.junitfastrunner.model.TestClassInfo;
import jp.junitfastrunner.model.TestExecutionEvent;
import jp.junitfastrunner.model.TestRunStatus;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/**
 * Coordinates scanning, classpath resolution, incremental compilation, and isolated JUnit execution.
 * All compilations and test runs execute on a single dedicated worker thread to keep the Swing EDT
 * responsive and preserve Playwright Java's single-thread affinity.
 */
public class RunnerEngine {

    public static class RunRequest {
        private final Path projectDir;
        private final String className;
        private final String methodName; // nullable for class-level run
        private final boolean fullRecompile;
        private final String systemPropertiesText;

        public RunRequest(Path projectDir, String className, String methodName,
                          boolean fullRecompile, String systemPropertiesText) {
            this.projectDir = projectDir;
            this.className = className;
            this.methodName = methodName;
            this.fullRecompile = fullRecompile;
            this.systemPropertiesText = systemPropertiesText;
        }

        public Path getProjectDir() { return projectDir; }
        public String getClassName() { return className; }
        public String getMethodName() { return methodName; }
        public boolean isFullRecompile() { return fullRecompile; }
        public String getSystemPropertiesText() { return systemPropertiesText; }
    }

    public interface RunCallbacks {
        default void onStatusChanged(String statusText) {}
        default void onLogLine(String line) {}
        default void onTestEvent(TestExecutionEvent event) {}
        default void onCompleted(RunResult result) {}
    }

    private final TestSourceScanner scanner = new TestSourceScanner();
    private final ClasspathManager classpathManager = new ClasspathManager();
    private final IncrementalJavaCompiler compiler = new IncrementalJavaCompiler();
    private final IsolatedJUnitExecutor executor = new IsolatedJUnitExecutor();

    private final ExecutorService singleWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "junit-fast-runner-worker");
        t.setDaemon(true);
        return t;
    });

    public List<TestClassInfo> scanTests(Path projectDir) throws IOException {
        return scanner.scanProject(projectDir);
    }

    private final Object runLock = new Object();
    private Thread runningThread;
    private boolean cancelRequested;

    public Future<RunResult> runAsync(RunRequest request, RunCallbacks callbacks) {
        return singleWorker.submit(() -> {
            synchronized (runLock) {
                runningThread = Thread.currentThread();
                cancelRequested = false;
            }
            RunResult result;
            try {
                result = executeSync(request, callbacks);
            } finally {
                synchronized (runLock) {
                    runningThread = null;
                    // Clear any pending interrupt so the worker thread stays usable for the next run.
                    Thread.interrupted();
                }
            }
            if (callbacks != null) {
                callbacks.onCompleted(result);
            }
            return result;
        });
    }

    /**
     * Requests cancellation of the run currently in progress (best effort).
     * Interrupts the worker thread, which makes blocking calls (e.g. Playwright waits, Thread.sleep) fail fast.
     * Code that never checks for interruption (busy loops) cannot be stopped.
     *
     * @return true if a run was in progress and cancellation was requested
     */
    public boolean cancelRunning() {
        synchronized (runLock) {
            if (runningThread == null) return false;
            cancelRequested = true;
            runningThread.interrupt();
            return true;
        }
    }

    private boolean isCancelRequested() {
        synchronized (runLock) {
            return cancelRequested;
        }
    }

    public RunResult runSync(RunRequest request, RunCallbacks callbacks) throws Exception {
        return singleWorker.submit(() -> executeSync(request, callbacks)).get();
    }

    public Future<Integer> refreshClasspathAsync(Path projectDir, Consumer<String> logConsumer, Consumer<Integer> onDone) {
        return singleWorker.submit(() -> {
            try {
                int code = classpathManager.generateClasspathFile(projectDir, logConsumer);
                if (onDone != null) onDone.accept(code);
                return code;
            } catch (Exception e) {
                logConsumer.accept("cp.txt 生成エラー: " + e.getMessage());
                if (onDone != null) onDone.accept(-1);
                return -1;
            }
        });
    }

    private RunResult executeSync(RunRequest request, RunCallbacks callbacks) {
        RunCallbacks cb = callbacks != null ? callbacks : new RunCallbacks() {};
        Path projectDir = request.getProjectDir().toAbsolutePath().normalize();
        String targetLabel = request.getMethodName() != null && !request.getMethodName().isBlank()
                ? request.getClassName() + "#" + request.getMethodName()
                : request.getClassName();

        cb.onStatusChanged("クラスパス読み込み中...");
        ClasspathManager.ResolvedClasspath resolvedCp;
        try {
            resolvedCp = classpathManager.resolve(projectDir);
        } catch (IOException e) {
            String msg = "クラスパスの読み込みに失敗しました: " + e.getMessage();
            cb.onLogLine(msg);
            return RunResult.executionError(0, 0, "", msg);
        }

        if (!resolvedCp.isCpTxtFound()) {
            cb.onLogLine("[警告] cp.txt が見つかりません。「cp.txt更新」ボタンで生成してください: " + projectDir.resolve("cp.txt"));
        }
        if (resolvedCp.getFallbackLauncherJar() != null) {
            cb.onLogLine("[情報] cp.txt に junit-platform-launcher が無いため自動補完しました: " + resolvedCp.getFallbackLauncherJar());
        }

        if (isCancelRequested()) {
            return cancelledResult(cb, 0, 0);
        }

        cb.onStatusChanged("コンパイル中...");
        IncrementalJavaCompiler.CompileResult compileResult =
                compiler.compile(projectDir, resolvedCp.getEntries(), request.isFullRecompile());

        if (!compileResult.getDiagnosticsOutput().isBlank()) {
            cb.onLogLine(compileResult.getDiagnosticsOutput().stripTrailing());
        }

        if (!compileResult.isSuccess()) {
            cb.onLogLine("コンパイル失敗 (" + compileResult.getElapsedMs() + " ms): " + compileResult.getErrorMessage());
            cb.onStatusChanged("コンパイルエラー (" + compileResult.getElapsedMs() + " ms)");
            return RunResult.compileError(compileResult.getElapsedMs(), compileResult.getCompiledFileCount(),
                    compileResult.getDiagnosticsOutput(), compileResult.getErrorMessage());
        }

        cb.onLogLine(String.format("コンパイル完了: %d ファイル (%d ms)",
                compileResult.getCompiledFileCount(), compileResult.getElapsedMs()));

        if (isCancelRequested()) {
            return cancelledResult(cb, compileResult.getElapsedMs(), compileResult.getCompiledFileCount());
        }

        cb.onStatusChanged("実行中: " + targetLabel);
        cb.onLogLine("=== テスト実行開始: " + targetLabel + " ===");

        Map<String, String> sysProps = IsolatedJUnitExecutor.parseSystemProperties(request.getSystemPropertiesText());
        if (!sysProps.isEmpty()) {
            cb.onLogLine("システムプロパティ: " + sysProps);
        }

        IsolatedJUnitExecutor.ExecutionOutput execOut = executor.execute(
                compileResult.getOutputDir(),
                resolvedCp.getEntries(),
                request.getClassName(),
                request.getMethodName(),
                sysProps,
                cb::onLogLine,
                cb::onTestEvent
        );

        int passed = 0;
        int failed = 0;
        int skipped = 0;
        for (TestExecutionEvent ev : execOut.getEvents()) {
            if (ev.getStatus() == TestRunStatus.PASSED) passed++;
            else if (ev.getStatus() == TestRunStatus.FAILED) failed++;
            else if (ev.getStatus() == TestRunStatus.SKIPPED) skipped++;
        }

        if (isCancelRequested()) {
            cb.onLogLine("");
            cb.onLogLine("=== キャンセルされました (" + execOut.getElapsedMs() + " ms) ===");
            cb.onStatusChanged("キャンセルしました");
            return new RunResult(
                    true,
                    compileResult.getElapsedMs(),
                    compileResult.getCompiledFileCount(),
                    compileResult.getDiagnosticsOutput(),
                    execOut.getElapsedMs(),
                    passed, failed, skipped,
                    execOut.getEvents(),
                    "キャンセルされました"
            );
        }

        if (execOut.getErrorMessage() != null) {
            cb.onLogLine("[エラー] " + execOut.getErrorMessage());
        }

        for (TestExecutionEvent ev : execOut.getEvents()) {
            if (ev.getStatus() == TestRunStatus.FAILED) {
                cb.onLogLine("");
                cb.onLogLine("--- 失敗: " + ev.getClassName() + "#" + ev.getMethodName()
                        + " (" + ev.getDisplayName() + ") ---");
                if (ev.getStackTrace() != null) {
                    cb.onLogLine(ev.getStackTrace().stripTrailing());
                } else if (ev.getFailureMessage() != null) {
                    cb.onLogLine(ev.getFailureMessage());
                }
            }
        }

        cb.onLogLine("");
        cb.onLogLine(String.format("=== 完了 (%d ms) | 成功: %d / 失敗: %d / スキップ: %d ===",
                execOut.getElapsedMs(), passed, failed, skipped));

        long totalMs = compileResult.getElapsedMs() + execOut.getElapsedMs();
        cb.onStatusChanged(String.format("完了 (%d ms) - 成功: %d / 失敗: %d / スキップ: %d",
                totalMs, passed, failed, skipped));

        return new RunResult(
                true,
                compileResult.getElapsedMs(),
                compileResult.getCompiledFileCount(),
                compileResult.getDiagnosticsOutput(),
                execOut.getElapsedMs(),
                passed, failed, skipped,
                execOut.getEvents(),
                execOut.getErrorMessage()
        );
    }

    private RunResult cancelledResult(RunCallbacks cb, long compileMs, int compiledFiles) {
        cb.onLogLine("=== キャンセルされました ===");
        cb.onStatusChanged("キャンセルしました");
        return new RunResult(true, compileMs, compiledFiles, "", 0, 0, 0, 0, List.of(), "キャンセルされました");
    }

    public void shutdown() {
        singleWorker.shutdownNow();
    }
}
