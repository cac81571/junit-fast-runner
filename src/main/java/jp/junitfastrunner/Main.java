package jp.junitfastrunner;

import com.formdev.flatlaf.FlatLightLaf;
import jp.junitfastrunner.engine.RunnerEngine;
import jp.junitfastrunner.model.RunResult;
import jp.junitfastrunner.model.TestClassInfo;
import jp.junitfastrunner.model.TestMethodInfo;
import jp.junitfastrunner.ui.MainFrame;

import javax.swing.*;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;

/**
 * Entry point for JUnit Fast Runner.
 * Launches the Swing + FlatLaf GUI by default, or headless CLI mode when '--cli' is passed.
 */
public class Main {

    public static void main(String[] args) throws Exception {
        for (String arg : args) {
            if ("--cli".equals(arg)) {
                int exitCode = runCli(args);
                System.exit(exitCode);
                return;
            }
        }

        SwingUtilities.invokeLater(() -> {
            FlatLightLaf.setup();
            MainFrame frame = new MainFrame();
            frame.setVisible(true);
        });
    }

    private static int runCli(String[] args) throws Exception {
        String projectPath = null;
        String className = null;
        String methodName = null;
        boolean fullRecompile = false;
        boolean listOnly = false;
        StringBuilder sysProps = new StringBuilder();

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--cli" -> {}
                case "--project" -> { if (i + 1 < args.length) projectPath = args[++i]; }
                case "--class" -> { if (i + 1 < args.length) className = args[++i]; }
                case "--method" -> { if (i + 1 < args.length) methodName = args[++i]; }
                case "--full-recompile" -> fullRecompile = true;
                case "--list" -> listOnly = true;
                default -> {
                    if (args[i].startsWith("-D")) {
                        if (!sysProps.isEmpty()) sysProps.append(' ');
                        sysProps.append(args[i]);
                    }
                }
            }
        }

        if (projectPath == null) {
            System.err.println("Usage: --cli --project <dir> [--list | --class <fqcn> [--method <name>]] [--full-recompile] [-Dkey=value ...]");
            return 2;
        }

        // Capture real stdout before IsolatedJUnitExecutor redirects System.out
        final PrintStream realOut = System.out;

        RunnerEngine engine = new RunnerEngine();
        try {
            Path projectDir = Path.of(projectPath);
            if (listOnly) {
                List<TestClassInfo> classes = engine.scanTests(projectDir);
                for (TestClassInfo c : classes) {
                    realOut.println("CLASS " + c.getFqcn());
                    for (TestMethodInfo m : c.getMethods()) {
                        realOut.println("  METHOD " + m.getMethodName() + " (" + m.getAnnotationType() + ")");
                    }
                }
                return 0;
            }

            if (className == null) {
                System.err.println("--class <fqcn> is required unless --list is specified.");
                return 2;
            }

            RunnerEngine.RunRequest req = new RunnerEngine.RunRequest(
                    projectDir, className, methodName, fullRecompile, sysProps.toString());

            RunResult result = engine.runSync(req, new RunnerEngine.RunCallbacks() {
                @Override
                public void onLogLine(String line) {
                    realOut.println(line);
                }
            });

            return result.isAllPassed() ? 0 : 1;
        } finally {
            engine.shutdown();
        }
    }
}
