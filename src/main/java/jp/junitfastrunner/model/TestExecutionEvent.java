package jp.junitfastrunner.model;

public class TestExecutionEvent {
    private final String className;
    private final String methodName;
    private final String displayName;
    private final TestRunStatus status;
    private final long elapsedMs;
    private final String failureMessage;
    private final String stackTrace;

    public TestExecutionEvent(String className, String methodName, String displayName,
                              TestRunStatus status, long elapsedMs,
                              String failureMessage, String stackTrace) {
        this.className = className;
        this.methodName = methodName;
        this.displayName = displayName;
        this.status = status;
        this.elapsedMs = elapsedMs;
        this.failureMessage = failureMessage;
        this.stackTrace = stackTrace;
    }

    public String getClassName() { return className; }
    public String getMethodName() { return methodName; }
    public String getDisplayName() { return displayName; }
    public TestRunStatus getStatus() { return status; }
    public long getElapsedMs() { return elapsedMs; }
    public String getFailureMessage() { return failureMessage; }
    public String getStackTrace() { return stackTrace; }
}
