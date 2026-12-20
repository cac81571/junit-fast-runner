package jp.junitfastrunner.model;

public class TestMethodInfo {
    private final String methodName;
    private final String annotationType;
    private final int lineNumber;

    public TestMethodInfo(String methodName, String annotationType, int lineNumber) {
        this.methodName = methodName;
        this.annotationType = annotationType;
        this.lineNumber = lineNumber;
    }

    public String getMethodName() {
        return methodName;
    }

    public String getAnnotationType() {
        return annotationType;
    }

    public int getLineNumber() {
        return lineNumber;
    }

    @Override
    public String toString() {
        return methodName;
    }
}
