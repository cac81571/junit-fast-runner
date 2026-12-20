package jp.junitfastrunner.model;

import java.util.Collections;
import java.util.List;

public class RunResult {
    private final boolean compileSuccess;
    private final long compileTimeMs;
    private final int compiledFileCount;
    private final String compileOutput;
    private final long executionTimeMs;
    private final int passedCount;
    private final int failedCount;
    private final int skippedCount;
    private final List<TestExecutionEvent> events;
    private final String errorMessage;

    public RunResult(boolean compileSuccess, long compileTimeMs, int compiledFileCount, String compileOutput,
                     long executionTimeMs, int passedCount, int failedCount, int skippedCount,
                     List<TestExecutionEvent> events, String errorMessage) {
        this.compileSuccess = compileSuccess;
        this.compileTimeMs = compileTimeMs;
        this.compiledFileCount = compiledFileCount;
        this.compileOutput = compileOutput == null ? "" : compileOutput;
        this.executionTimeMs = executionTimeMs;
        this.passedCount = passedCount;
        this.failedCount = failedCount;
        this.skippedCount = skippedCount;
        this.events = events == null ? Collections.emptyList() : Collections.unmodifiableList(events);
        this.errorMessage = errorMessage;
    }

    public static RunResult compileError(long compileTimeMs, int compiledFileCount, String compileOutput, String errorMessage) {
        return new RunResult(false, compileTimeMs, compiledFileCount, compileOutput, 0, 0, 0, 0,
                Collections.emptyList(), errorMessage);
    }

    public static RunResult executionError(long compileTimeMs, int compiledFileCount, String compileOutput, String errorMessage) {
        return new RunResult(true, compileTimeMs, compiledFileCount, compileOutput, 0, 0, 0, 0,
                Collections.emptyList(), errorMessage);
    }

    public boolean isCompileSuccess() { return compileSuccess; }
    public long getCompileTimeMs() { return compileTimeMs; }
    public int getCompiledFileCount() { return compiledFileCount; }
    public String getCompileOutput() { return compileOutput; }
    public long getExecutionTimeMs() { return executionTimeMs; }
    public int getPassedCount() { return passedCount; }
    public int getFailedCount() { return failedCount; }
    public int getSkippedCount() { return skippedCount; }
    public List<TestExecutionEvent> getEvents() { return events; }
    public String getErrorMessage() { return errorMessage; }
    public boolean isAllPassed() { return compileSuccess && errorMessage == null && failedCount == 0 && passedCount > 0; }
}
