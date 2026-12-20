package jp.junitfastrunner.ui;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * An external editor definition: display name, executable and an argument template.
 * <p>
 * Placeholders usable in the argument template: {@code {file}} (absolute path) and {@code {line}} (1-based line).
 * If the template is blank, {@code {file}} is used.
 */
public record ExternalEditor(String name, String command, String args) {

    public static final String DEFAULT_ARGS = "{file}";

    public ExternalEditor {
        name = name == null ? "" : name.trim();
        command = command == null ? "" : command.trim();
        args = args == null ? "" : args.trim();
    }

    public static ExternalEditor empty() {
        return new ExternalEditor("", "", "");
    }

    public boolean isConfigured() {
        return !command.isEmpty();
    }

    /** Name shown in menus: the explicit name, or the executable's file name when no name was given. */
    public String displayName() {
        if (!name.isEmpty()) return name;
        String c = command;
        int idx = Math.max(c.lastIndexOf('\\'), c.lastIndexOf('/'));
        return idx >= 0 && idx < c.length() - 1 ? c.substring(idx + 1) : c;
    }

    /** Builds the full command line for the given file and line. */
    public List<String> buildCommandLine(Path file, int line) {
        String template = args.isEmpty() ? DEFAULT_ARGS : args;
        String filePath = file.toAbsolutePath().toString();
        String lineText = String.valueOf(Math.max(1, line));

        List<String> cmd = new ArrayList<>();
        if (needsCmdWrapper(command)) {
            cmd.add("cmd.exe");
            cmd.add("/c");
        }
        cmd.add(command);
        // Substitute after tokenizing so paths containing spaces stay a single argument.
        for (String token : tokenize(template)) {
            cmd.add(token.replace("{file}", filePath).replace("{line}", lineText));
        }
        return cmd;
    }

    /** Starts the editor and returns immediately (the process is not waited for). */
    public void launch(Path file, int line) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(buildCommandLine(file, line));
        pb.redirectErrorStream(true);
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        pb.start();
    }

    /**
     * On Windows, launchers such as {@code code} / {@code idea} are .cmd scripts that CreateProcess cannot
     * start directly, so they have to go through cmd.exe.
     */
    private static boolean needsCmdWrapper(String command) {
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
            return false;
        }
        String lower = command.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".cmd") || lower.endsWith(".bat")) {
            return true;
        }
        boolean hasSeparator = command.indexOf('\\') >= 0 || command.indexOf('/') >= 0;
        boolean hasExtension = lower.endsWith(".exe") || lower.endsWith(".com");
        // Bare command name (e.g. "code"): resolved through PATH, which may be a .cmd script.
        return !hasSeparator && !hasExtension;
    }

    static List<String> tokenize(String input) {
        List<String> tokens = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean inQuotes = false;
        boolean hasToken = false;
        char quote = 0;
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (inQuotes) {
                if (c == quote) {
                    inQuotes = false;
                } else {
                    cur.append(c);
                }
            } else if (c == '"' || c == '\'') {
                inQuotes = true;
                quote = c;
                hasToken = true;
            } else if (Character.isWhitespace(c)) {
                if (hasToken) {
                    tokens.add(cur.toString());
                    cur.setLength(0);
                    hasToken = false;
                }
            } else {
                cur.append(c);
                hasToken = true;
            }
        }
        if (hasToken) {
            tokens.add(cur.toString());
        }
        return tokens;
    }
}
