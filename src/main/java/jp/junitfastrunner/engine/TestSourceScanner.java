package jp.junitfastrunner.engine;

import jp.junitfastrunner.model.TestClassInfo;
import jp.junitfastrunner.model.TestMethodInfo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Lightweight, comment/string-safe Java source scanner that discovers JUnit 5 test classes and methods.
 */
public class TestSourceScanner {

    private static final Pattern PACKAGE_PATTERN = Pattern.compile("\\bpackage\\s+([a-zA-Z_][a-zA-Z0-9_.]*)\\s*;");
    private static final Set<String> TEST_ANNOTATIONS = Set.of(
            "Test", "ParameterizedTest", "RepeatedTest", "TestFactory",
            "org.junit.jupiter.api.Test",
            "org.junit.jupiter.params.ParameterizedTest",
            "org.junit.jupiter.api.RepeatedTest",
            "org.junit.jupiter.api.TestFactory"
    );

    public List<TestClassInfo> scanProject(Path projectDir) throws IOException {
        Path testSrcDir = projectDir.resolve("src").resolve("test").resolve("java");
        if (!Files.isDirectory(testSrcDir)) {
            return List.of();
        }

        List<TestClassInfo> result = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(testSrcDir)) {
            List<Path> javaFiles = walk
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".java"))
                    .sorted()
                    .toList();

            for (Path file : javaFiles) {
                TestClassInfo info = scanFile(file);
                if (info != null && !info.getMethods().isEmpty()) {
                    result.add(info);
                }
            }
        }
        result.sort(Comparator.comparing(TestClassInfo::getFqcn));
        return result;
    }

    public TestClassInfo scanFile(Path javaFile) throws IOException {
        String raw = Files.readString(javaFile, StandardCharsets.UTF_8);
        String stripped = stripCommentsAndStrings(raw);

        String packageName = "";
        Matcher pkgMatcher = PACKAGE_PATTERN.matcher(stripped);
        if (pkgMatcher.find()) {
            packageName = pkgMatcher.group(1);
        }

        // Tokenize stripped source while tracking brace depth and line numbers
        List<Token> tokens = tokenize(stripped);

        String topClassName = null;
        boolean topClassAbstract = false;
        int braceDepth = 0;

        // First pass: find top-level class name and methods at braceDepth == 1
        List<TestMethodInfo> methods = new ArrayList<>();
        int i = 0;
        while (i < tokens.size()) {
            Token t = tokens.get(i);
            if (t.text.equals("{")) {
                braceDepth++;
                i++;
                continue;
            }
            if (t.text.equals("}")) {
                braceDepth = Math.max(0, braceDepth - 1);
                i++;
                continue;
            }

            // Top-level class declaration at depth 0
            if (braceDepth == 0 && topClassName == null && t.text.equals("class")) {
                // Check if preceded by 'abstract' in recent tokens
                for (int b = i - 1; b >= Math.max(0, i - 5); b--) {
                    String prev = tokens.get(b).text;
                    if (prev.equals(";") || prev.equals("}")) break;
                    if (prev.equals("abstract")) {
                        topClassAbstract = true;
                        break;
                    }
                }
                if (i + 1 < tokens.size() && isIdentifier(tokens.get(i + 1).text)) {
                    topClassName = tokens.get(i + 1).text;
                }
                i++;
                continue;
            }

            // Inside top-level class body: look for test annotations
            if (braceDepth == 1 && topClassName != null && !topClassAbstract && t.text.equals("@")) {
                AnnotationParse parsed = parseAnnotationName(tokens, i);
                if (parsed != null && TEST_ANNOTATIONS.contains(parsed.name)) {
                    String shortAnn = "@" + simpleAnnotationName(parsed.name);
                    int annLine = t.line;
                    int nextIdx = skipAnnotationArgs(tokens, parsed.nextIndex);

                    // Skip any additional annotations on the same method
                    while (nextIdx < tokens.size() && tokens.get(nextIdx).text.equals("@")) {
                        AnnotationParse extra = parseAnnotationName(tokens, nextIdx);
                        if (extra == null) break;
                        nextIdx = skipAnnotationArgs(tokens, extra.nextIndex);
                    }

                    // Now find the method name: the identifier immediately preceding '(' before '{' or ';'
                    String methodName = findMethodName(tokens, nextIdx);
                    if (methodName != null) {
                        methods.add(new TestMethodInfo(methodName, shortAnn, annLine));
                    }
                    i = nextIdx;
                    continue;
                }
            }
            i++;
        }

        if (topClassName == null || topClassAbstract) {
            return null;
        }
        return new TestClassInfo(packageName, topClassName, javaFile, methods);
    }

    private static String simpleAnnotationName(String name) {
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot + 1) : name;
    }

    private static AnnotationParse parseAnnotationName(List<Token> tokens, int atIdx) {
        if (atIdx + 1 >= tokens.size() || !isIdentifier(tokens.get(atIdx + 1).text)) {
            return null;
        }
        StringBuilder sb = new StringBuilder(tokens.get(atIdx + 1).text);
        int idx = atIdx + 2;
        while (idx + 1 < tokens.size() && tokens.get(idx).text.equals(".") && isIdentifier(tokens.get(idx + 1).text)) {
            sb.append('.').append(tokens.get(idx + 1).text);
            idx += 2;
        }
        return new AnnotationParse(sb.toString(), idx);
    }

    private static int skipAnnotationArgs(List<Token> tokens, int idx) {
        if (idx < tokens.size() && tokens.get(idx).text.equals("(")) {
            int depth = 1;
            idx++;
            while (idx < tokens.size() && depth > 0) {
                String txt = tokens.get(idx).text;
                if (txt.equals("(")) depth++;
                else if (txt.equals(")")) depth--;
                idx++;
            }
        }
        return idx;
    }

    private static String findMethodName(List<Token> tokens, int startIdx) {
        int angleDepth = 0;
        for (int idx = startIdx; idx < tokens.size(); idx++) {
            String txt = tokens.get(idx).text;
            if (txt.equals("{") || txt.equals(";") || txt.equals("=")) {
                return null;
            }
            if (txt.equals("<")) {
                angleDepth++;
            } else if (txt.equals(">")) {
                angleDepth = Math.max(0, angleDepth - 1);
            } else if (angleDepth == 0 && txt.equals("(")) {
                if (idx > startIdx && isIdentifier(tokens.get(idx - 1).text)) {
                    return tokens.get(idx - 1).text;
                }
                return null;
            }
        }
        return null;
    }

    private static boolean isIdentifier(String s) {
        if (s == null || s.isEmpty()) return false;
        if (!Character.isJavaIdentifierStart(s.charAt(0))) return false;
        for (int i = 1; i < s.length(); i++) {
            if (!Character.isJavaIdentifierPart(s.charAt(i))) return false;
        }
        return true;
    }

    /**
     * Replaces comments, string literals, text blocks, and char literals with spaces,
     * keeping all newline characters intact so line numbers remain accurate.
     */
    static String stripCommentsAndStrings(String src) {
        StringBuilder out = new StringBuilder(src.length());
        int n = src.length();
        int i = 0;
        while (i < n) {
            char c = src.charAt(i);
            char next = (i + 1 < n) ? src.charAt(i + 1) : 0;

            // Line comment
            if (c == '/' && next == '/') {
                out.append("  ");
                i += 2;
                while (i < n && src.charAt(i) != '\n') {
                    out.append(src.charAt(i) == '\r' ? '\r' : ' ');
                    i++;
                }
                continue;
            }
            // Block comment
            if (c == '/' && next == '*') {
                out.append("  ");
                i += 2;
                while (i < n) {
                    if (src.charAt(i) == '*' && i + 1 < n && src.charAt(i + 1) == '/') {
                        out.append("  ");
                        i += 2;
                        break;
                    }
                    char ch = src.charAt(i);
                    out.append((ch == '\n' || ch == '\r') ? ch : ' ');
                    i++;
                }
                continue;
            }
            // Text block """..."""
            if (c == '"' && i + 2 < n && src.charAt(i + 1) == '"' && src.charAt(i + 2) == '"') {
                out.append("   ");
                i += 3;
                while (i < n) {
                    char ch = src.charAt(i);
                    if (ch == '\\' && i + 1 < n) {
                        out.append("  ");
                        i += 2;
                        continue;
                    }
                    if (ch == '"' && i + 2 < n && src.charAt(i + 1) == '"' && src.charAt(i + 2) == '"') {
                        out.append("   ");
                        i += 3;
                        break;
                    }
                    out.append((ch == '\n' || ch == '\r') ? ch : ' ');
                    i++;
                }
                continue;
            }
            // Regular string literal
            if (c == '"') {
                out.append(' ');
                i++;
                while (i < n) {
                    char ch = src.charAt(i);
                    if (ch == '\\' && i + 1 < n) {
                        out.append("  ");
                        i += 2;
                        continue;
                    }
                    out.append((ch == '\n' || ch == '\r') ? ch : ' ');
                    i++;
                    if (ch == '"') break;
                }
                continue;
            }
            // Char literal
            if (c == '\'') {
                out.append(' ');
                i++;
                while (i < n) {
                    char ch = src.charAt(i);
                    if (ch == '\\' && i + 1 < n) {
                        out.append("  ");
                        i += 2;
                        continue;
                    }
                    out.append((ch == '\n' || ch == '\r') ? ch : ' ');
                    i++;
                    if (ch == '\'') break;
                }
                continue;
            }

            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static List<Token> tokenize(String s) {
        List<Token> tokens = new ArrayList<>();
        int line = 1;
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '\n') {
                line++;
                i++;
                continue;
            }
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (Character.isJavaIdentifierStart(c)) {
                int start = i;
                i++;
                while (i < n && Character.isJavaIdentifierPart(s.charAt(i))) {
                    i++;
                }
                tokens.add(new Token(s.substring(start, i), line));
            } else {
                tokens.add(new Token(String.valueOf(c), line));
                i++;
            }
        }
        return tokens;
    }

    private record Token(String text, int line) {}
    private record AnnotationParse(String name, int nextIndex) {}
}
