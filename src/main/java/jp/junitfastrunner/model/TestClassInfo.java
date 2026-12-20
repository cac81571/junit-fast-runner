package jp.junitfastrunner.model;

import java.nio.file.Path;
import java.util.Collections;
import java.util.List;

public class TestClassInfo {
    private final String packageName;
    private final String simpleClassName;
    private final String fqcn;
    private final Path sourceFile;
    private final List<TestMethodInfo> methods;

    public TestClassInfo(String packageName, String simpleClassName, Path sourceFile, List<TestMethodInfo> methods) {
        this.packageName = packageName == null ? "" : packageName;
        this.simpleClassName = simpleClassName;
        this.fqcn = this.packageName.isEmpty() ? simpleClassName : this.packageName + "." + simpleClassName;
        this.sourceFile = sourceFile;
        this.methods = Collections.unmodifiableList(methods);
    }

    public String getPackageName() {
        return packageName;
    }

    public String getSimpleClassName() {
        return simpleClassName;
    }

    public String getFqcn() {
        return fqcn;
    }

    public Path getSourceFile() {
        return sourceFile;
    }

    public List<TestMethodInfo> getMethods() {
        return methods;
    }

    @Override
    public String toString() {
        return fqcn;
    }
}
