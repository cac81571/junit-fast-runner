package jp.junitfastrunner.engine;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * In-JVM Java compiler backed by ToolProvider.getSystemJavaCompiler().
 * Tracks file modification times per project for fast incremental recompilation.
 */
public class IncrementalJavaCompiler {

    public static class CompileResult {
        private final boolean success;
        private final long elapsedMs;
        private final int compiledFileCount;
        private final Path outputDir;
        private final String diagnosticsOutput;
        private final String errorMessage;

        public CompileResult(boolean success, long elapsedMs, int compiledFileCount, Path outputDir,
                             String diagnosticsOutput, String errorMessage) {
            this.success = success;
            this.elapsedMs = elapsedMs;
            this.compiledFileCount = compiledFileCount;
            this.outputDir = outputDir;
            this.diagnosticsOutput = diagnosticsOutput;
            this.errorMessage = errorMessage;
        }

        public boolean isSuccess() { return success; }
        public long getElapsedMs() { return elapsedMs; }
        public int getCompiledFileCount() { return compiledFileCount; }
        public Path getOutputDir() { return outputDir; }
        public String getDiagnosticsOutput() { return diagnosticsOutput; }
        public String getErrorMessage() { return errorMessage; }
    }

    private final Map<Path, Map<Path, Long>> lastModifiedByProject = new HashMap<>();

    public Path getOutputDir(Path projectDir) {
        return projectDir.resolve("target").resolve("fast-runner-classes");
    }

    public void clearCache(Path projectDir) {
        lastModifiedByProject.remove(projectDir.toAbsolutePath().normalize());
    }

    public CompileResult compile(Path projectDir, List<Path> classpathEntries, boolean fullRecompile) {
        long startNs = System.nanoTime();
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            return new CompileResult(false, 0, 0, getOutputDir(projectDir), "",
                    "Javaコンパイラが見つかりません。JREではなく JDK (Java 17以上) で起動してください。");
        }

        Path normProject = projectDir.toAbsolutePath().normalize();
        Path outputDir = getOutputDir(normProject);

        try {
            List<Path> allSources = collectJavaSources(normProject);
            if (allSources.isEmpty()) {
                return new CompileResult(false, 0, 0, outputDir, "",
                        "コンパイル対象の .java ファイルが見つかりません (src/test/java)。");
            }

            Map<Path, Long> prevTimestamps = lastModifiedByProject.get(normProject);
            Map<Path, Long> currentTimestamps = new HashMap<>();
            for (Path src : allSources) {
                currentTimestamps.put(src, Files.getLastModifiedTime(src).toMillis());
            }

            boolean needFull = fullRecompile
                    || prevTimestamps == null
                    || !Files.isDirectory(outputDir)
                    || hasDeletedFiles(prevTimestamps.keySet(), currentTimestamps.keySet());

            List<Path> toCompile;
            if (needFull) {
                cleanDirectory(outputDir);
                Files.createDirectories(outputDir);
                toCompile = allSources;
            } else {
                toCompile = new ArrayList<>();
                for (Map.Entry<Path, Long> e : currentTimestamps.entrySet()) {
                    Long oldTime = prevTimestamps.get(e.getKey());
                    if (oldTime == null || !oldTime.equals(e.getValue())) {
                        toCompile.add(e.getKey());
                    }
                }
            }

            if (toCompile.isEmpty()) {
                long elapsed = (System.nanoTime() - startNs) / 1_000_000L;
                return new CompileResult(true, elapsed, 0, outputDir, "", null);
            }

            CompileAttempt attempt = runJavac(compiler, toCompile, outputDir, classpathEntries, !needFull);
            if (!attempt.success && !needFull) {
                // Retry once with full recompile in case a base class signature changed
                cleanDirectory(outputDir);
                Files.createDirectories(outputDir);
                toCompile = allSources;
                attempt = runJavac(compiler, toCompile, outputDir, classpathEntries, false);
            }

            long elapsed = (System.nanoTime() - startNs) / 1_000_000L;
            if (attempt.success) {
                lastModifiedByProject.put(normProject, currentTimestamps);
                return new CompileResult(true, elapsed, toCompile.size(), outputDir, attempt.output, null);
            } else {
                // Invalidate cache if full compile failed so next attempt won't skip broken files
                if (needFull) {
                    lastModifiedByProject.remove(normProject);
                }
                return new CompileResult(false, elapsed, toCompile.size(), outputDir, attempt.output,
                        "コンパイルエラーが発生しました。ログを確認してください。");
            }
        } catch (IOException e) {
            long elapsed = (System.nanoTime() - startNs) / 1_000_000L;
            return new CompileResult(false, elapsed, 0, outputDir, "",
                    "コンパイル準備中にエラーが発生しました: " + e.getMessage());
        }
    }

    private CompileAttempt runJavac(JavaCompiler compiler, List<Path> sources, Path outputDir,
                                    List<Path> classpathEntries, boolean includeOutputDirInCp) throws IOException {
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager fm = compiler.getStandardFileManager(diagnostics, Locale.getDefault(), StandardCharsets.UTF_8)) {
            Iterable<? extends JavaFileObject> units = fm.getJavaFileObjectsFromPaths(sources);

            List<String> cpParts = new ArrayList<>();
            if (includeOutputDirInCp && Files.isDirectory(outputDir)) {
                cpParts.add(outputDir.toAbsolutePath().toString());
            }
            for (Path p : classpathEntries) {
                cpParts.add(p.toAbsolutePath().toString());
            }
            String cpString = String.join(File.pathSeparator, cpParts);

            List<String> options = new ArrayList<>();
            options.add("-encoding");
            options.add("UTF-8");
            options.add("-parameters");
            options.add("-d");
            options.add(outputDir.toAbsolutePath().toString());
            if (!cpString.isEmpty()) {
                options.add("-cp");
                options.add(cpString);
            }

            JavaCompiler.CompilationTask task = compiler.getTask(null, fm, diagnostics, options, null, units);
            boolean ok = Boolean.TRUE.equals(task.call());

            StringBuilder sb = new StringBuilder();
            for (Diagnostic<? extends JavaFileObject> d : diagnostics.getDiagnostics()) {
                if (d.getKind() == Diagnostic.Kind.ERROR || d.getKind() == Diagnostic.Kind.WARNING
                        || d.getKind() == Diagnostic.Kind.MANDATORY_WARNING) {
                    String srcName = d.getSource() != null ? d.getSource().getName() : "<unknown>";
                    sb.append("[").append(d.getKind()).append("] ")
                            .append(srcName).append(":").append(d.getLineNumber())
                            .append(":").append(d.getColumnNumber())
                            .append(" - ").append(d.getMessage(Locale.getDefault()))
                            .append(System.lineSeparator());
                }
            }
            return new CompileAttempt(ok, sb.toString());
        }
    }

    private static List<Path> collectJavaSources(Path projectDir) throws IOException {
        List<Path> sources = new ArrayList<>();
        collectFromDir(projectDir.resolve("src").resolve("main").resolve("java"), sources);
        collectFromDir(projectDir.resolve("src").resolve("test").resolve("java"), sources);
        return sources;
    }

    private static void collectFromDir(Path dir, List<Path> out) throws IOException {
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> walk = Files.walk(dir)) {
            List<Path> found = walk
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".java"))
                    .sorted()
                    .collect(Collectors.toList());
            out.addAll(found);
        }
    }

    private static boolean hasDeletedFiles(Set<Path> prev, Set<Path> curr) {
        Set<Path> missing = new HashSet<>(prev);
        missing.removeAll(curr);
        return !missing.isEmpty();
    }

    private static void cleanDirectory(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        try (Stream<Path> walk = Files.walk(dir)) {
            List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
            for (Path p : paths) {
                Files.deleteIfExists(p);
            }
        }
    }

    private record CompileAttempt(boolean success, String output) {}
}
