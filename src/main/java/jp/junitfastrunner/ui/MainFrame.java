package jp.junitfastrunner.ui;

import com.formdev.flatlaf.FlatClientProperties;
import jp.junitfastrunner.engine.RunnerEngine;
import jp.junitfastrunner.model.RunResult;
import jp.junitfastrunner.model.TestClassInfo;
import jp.junitfastrunner.model.TestExecutionEvent;
import jp.junitfastrunner.model.TestMethodInfo;
import jp.junitfastrunner.model.TestRunStatus;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Main Swing + FlatLaf desktop window for JUnit Fast Runner.
 */
public class MainFrame extends JFrame {

    private final RunnerEngine engine = new RunnerEngine();
    private final UserPreferences prefs = new UserPreferences();

    private final JTextField projectDirField = new JTextField();
    private final JButton browseButton = new JButton("参照...");
    private final JButton reloadButton = new JButton("再読込");
    private final JButton refreshCpButton = new JButton("cp.txt更新");
    private final JButton runButton = new JButton("実行 (F5)");
    private final JButton cancelButton = new JButton("中止 (Esc)");

    private final JTextField sysPropsField = new JTextField();
    private final JCheckBox fullRecompileCheck = new JCheckBox("フル再コンパイル");

    private final JTextField filterField = new JTextField();
    private final DefaultMutableTreeNode rootNode = new DefaultMutableTreeNode("テスト一覧");
    private final DefaultTreeModel treeModel = new DefaultTreeModel(rootNode);
    private final JTree testTree = new JTree(treeModel);

    private final JTextArea logArea = new JTextArea();
    private final JButton clearLogButton = new JButton("ログクリア");
    private final JLabel statusLabel = new JLabel("待機中");

    private List<TestClassInfo> allTestClasses = new ArrayList<>();
    private final Map<String, NodeStatus> statusMap = new HashMap<>();
    private volatile boolean busy = false;
    private volatile boolean cancelRequested = false;

    public MainFrame() {
        super("JUnit Fast Runner");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1120, 720);
        setMinimumSize(new Dimension(820, 520));
        setLocationRelativeTo(null);

        initUI();
        initKeyBindings();
        restorePreferences();

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                prefs.setLastProjectDir(projectDirField.getText().trim());
                prefs.setLastSystemProperties(sysPropsField.getText().trim());
                engine.shutdown();
            }
        });
    }

    private void initUI() {
        JPanel root = new JPanel(new BorderLayout(0, 6));
        root.setBorder(new EmptyBorder(8, 10, 8, 10));

        // --- Top toolbar (2 rows) ---
        JPanel topPanel = new JPanel(new GridBagLayout());
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(2, 4, 2, 4);
        gc.fill = GridBagConstraints.HORIZONTAL;

        // Row 0: Project dir + buttons
        gc.gridy = 0;
        gc.gridx = 0; gc.weightx = 0;
        topPanel.add(new JLabel("プロジェクト:"), gc);

        gc.gridx = 1; gc.weightx = 1.0;
        projectDirField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "Mavenプロジェクトのフォルダを選択してください");
        topPanel.add(projectDirField, gc);

        gc.gridx = 2; gc.weightx = 0;
        topPanel.add(browseButton, gc);

        gc.gridx = 3;
        topPanel.add(reloadButton, gc);

        gc.gridx = 4;
        refreshCpButton.setToolTipText("mvn dependency:build-classpath -Dmdep.outputFile=cp.txt を実行します");
        topPanel.add(refreshCpButton, gc);

        gc.gridx = 5;
        runButton.putClientProperty(FlatClientProperties.STYLE, "font: bold");
        topPanel.add(runButton, gc);

        gc.gridx = 6;
        cancelButton.setEnabled(false);
        cancelButton.setToolTipText("実行中のテストを中断します (割り込み)");
        topPanel.add(cancelButton, gc);

        // Row 1: System properties + full recompile
        gc.gridy = 1;
        gc.gridx = 0; gc.weightx = 0;
        topPanel.add(new JLabel("システムプロパティ:"), gc);

        gc.gridx = 1; gc.gridwidth = 3; gc.weightx = 1.0;
        sysPropsField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "-Dheadless=false -Dcdp=true");
        sysPropsField.setToolTipText("テスト実行時に適用する -Dkey=value をスペース区切りで入力");
        topPanel.add(sysPropsField, gc);

        gc.gridx = 4; gc.gridwidth = 2; gc.weightx = 0;
        topPanel.add(fullRecompileCheck, gc);

        root.add(topPanel, BorderLayout.NORTH);

        // --- Left pane: filter + test tree ---
        JPanel leftPanel = new JPanel(new BorderLayout(0, 6));
        filterField.putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "クラス/メソッド名で絞り込み...");
        filterField.putClientProperty(FlatClientProperties.TEXT_FIELD_SHOW_CLEAR_BUTTON, true);
        leftPanel.add(filterField, BorderLayout.NORTH);

        testTree.setRootVisible(false);
        testTree.setShowsRootHandles(true);
        testTree.setRowHeight(24);
        testTree.setCellRenderer(new TestTreeCellRenderer());
        leftPanel.add(new JScrollPane(testTree), BorderLayout.CENTER);

        // --- Right pane: log header + monospace log area ---
        JPanel rightPanel = new JPanel(new BorderLayout(0, 4));
        JPanel logHeader = new JPanel(new BorderLayout());
        JLabel logTitle = new JLabel("実行ログ");
        logTitle.setFont(logTitle.getFont().deriveFont(Font.BOLD));
        logHeader.add(logTitle, BorderLayout.WEST);
        logHeader.add(clearLogButton, BorderLayout.EAST);
        rightPanel.add(logHeader, BorderLayout.NORTH);

        logArea.setEditable(false);
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        logArea.setLineWrap(false);
        rightPanel.add(new JScrollPane(logArea), BorderLayout.CENTER);

        JSplitPane splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftPanel, rightPanel);
        splitPane.setDividerLocation(370);
        splitPane.setResizeWeight(0.32);
        root.add(splitPane, BorderLayout.CENTER);

        // --- Bottom status bar ---
        JPanel statusBar = new JPanel(new BorderLayout());
        statusBar.setBorder(new EmptyBorder(4, 2, 0, 2));
        statusBar.add(statusLabel, BorderLayout.WEST);
        root.add(statusBar, BorderLayout.SOUTH);

        setContentPane(root);

        // --- Listeners ---
        browseButton.addActionListener(e -> chooseProjectDir());
        reloadButton.addActionListener(e -> reloadTests());
        refreshCpButton.addActionListener(e -> refreshClasspath());
        runButton.addActionListener(e -> runSelectedNode());
        cancelButton.addActionListener(e -> cancelRun());
        clearLogButton.addActionListener(e -> logArea.setText(""));

        filterField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { rebuildTree(); }
            @Override public void removeUpdate(DocumentEvent e) { rebuildTree(); }
            @Override public void changedUpdate(DocumentEvent e) { rebuildTree(); }
        });

        testTree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    TreePath path = getRowPathAt(e.getX(), e.getY());
                    if (path != null) {
                        testTree.setSelectionPath(path);
                        runSelectedNode();
                    }
                }
            }

            @Override
            public void mousePressed(MouseEvent e) { maybeShowPopup(e); }
            @Override
            public void mouseReleased(MouseEvent e) { maybeShowPopup(e); }

            private void maybeShowPopup(MouseEvent e) {
                if (!e.isPopupTrigger()) return;
                TreePath path = getRowPathAt(e.getX(), e.getY());
                if (path == null) return;
                testTree.setSelectionPath(path);
                DefaultMutableTreeNode node = (DefaultMutableTreeNode) path.getLastPathComponent();
                Object obj = node.getUserObject();
                JPopupMenu menu = new JPopupMenu();
                Path sourceFile = null;
                int line = 1;
                if (obj instanceof ClassNodeData cnd) {
                    JMenuItem runCls = new JMenuItem("このクラスを実行");
                    runCls.addActionListener(ev -> runSelectedNode());
                    menu.add(runCls);
                    sourceFile = cnd.classInfo.getSourceFile();
                } else if (obj instanceof MethodNodeData mnd) {
                    JMenuItem runMethod = new JMenuItem("このメソッドを実行");
                    runMethod.addActionListener(ev -> runSelectedNode());
                    menu.add(runMethod);
                    sourceFile = mnd.classInfo.getSourceFile();
                    line = mnd.methodInfo.getLineNumber();
                }
                if (menu.getComponentCount() > 0) {
                    menu.addSeparator();
                    addEditorMenuItems(menu, sourceFile, line);
                    menu.show(testTree, e.getX(), e.getY());
                }
            }
        });
    }

    /** Returns the tree path of the row at the given point, regardless of the x position (whole row is hit-testable). */
    private TreePath getRowPathAt(int x, int y) {
        int row = testTree.getClosestRowForLocation(x, y);
        if (row < 0) return null;
        Rectangle bounds = testTree.getRowBounds(row);
        if (bounds == null || y < bounds.y || y >= bounds.y + bounds.height) return null;
        return testTree.getPathForRow(row);
    }

    /** Adds "open in external editor" items (one per configured editor) plus a settings entry. */
    private void addEditorMenuItems(JPopupMenu menu, Path sourceFile, int line) {
        boolean any = false;
        for (int i = 0; i < UserPreferences.EDITOR_SLOTS; i++) {
            ExternalEditor editor = prefs.getEditor(i);
            if (!editor.isConfigured()) continue;
            any = true;
            JMenuItem item = new JMenuItem("Open with " + editor.displayName());
            item.setEnabled(sourceFile != null);
            item.addActionListener(ev -> openInEditor(editor, sourceFile, line));
            menu.add(item);
        }
        if (any) {
            menu.addSeparator();
        }
        JMenuItem explorer = new JMenuItem("Open in Explorer");
        explorer.setEnabled(sourceFile != null);
        explorer.addActionListener(ev -> revealInExplorer(sourceFile));
        menu.add(explorer);
        menu.addSeparator();
        JMenuItem settings = new JMenuItem("外部エディタ設定...");
        settings.addActionListener(ev -> new EditorSettingsDialog(this, prefs).showDialog());
        menu.add(settings);
    }

    /** Opens the file's folder in the OS file manager, selecting the file on Windows. */
    private void revealInExplorer(Path sourceFile) {
        if (sourceFile == null || !Files.isRegularFile(sourceFile)) {
            appendLog("ソースファイルが見つかりません: " + sourceFile);
            return;
        }
        Path abs = sourceFile.toAbsolutePath();
        try {
            if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
                new ProcessBuilder("explorer.exe", "/select," + abs).start();
            } else if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                Desktop.getDesktop().open(abs.getParent().toFile());
            } else {
                appendLog("このOSではフォルダを開けません: " + abs.getParent());
            }
        } catch (Exception ex) {
            appendLog("[エラー] エクスプローラを開けません: " + ex.getMessage());
        }
    }

    private void openInEditor(ExternalEditor editor, Path sourceFile, int line) {
        if (sourceFile == null || !Files.isRegularFile(sourceFile)) {
            appendLog("ソースファイルが見つかりません: " + sourceFile);
            return;
        }
        try {
            editor.launch(sourceFile, line);
            statusLabel.setText(editor.displayName() + " で開きました: " + sourceFile.getFileName());
        } catch (Exception ex) {
            appendLog("[エラー] 外部エディタを起動できません (" + editor.displayName() + "): " + ex.getMessage());
            statusLabel.setText("外部エディタの起動に失敗しました");
        }
    }

    private void initKeyBindings() {
        JRootPane rp = getRootPane();
        InputMap im = rp.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap am = rp.getActionMap();

        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0), "runSelected");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, KeyEvent.CTRL_DOWN_MASK), "runSelected");
        am.put("runSelected", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                runSelectedNode();
            }
        });

        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "cancelRun");
        am.put("cancelRun", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                cancelRun();
            }
        });
    }

    private void restorePreferences() {
        String lastDir = prefs.getLastProjectDir();
        if (!lastDir.isEmpty()) {
            projectDirField.setText(lastDir);
            if (Files.isDirectory(Path.of(lastDir))) {
                reloadTests();
            }
        }
        sysPropsField.setText(prefs.getLastSystemProperties());
    }

    private void chooseProjectDir() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Mavenプロジェクトフォルダを選択");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        String cur = projectDirField.getText().trim();
        if (!cur.isEmpty() && Files.isDirectory(Path.of(cur))) {
            chooser.setCurrentDirectory(new File(cur));
        }
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            File selected = chooser.getSelectedFile();
            projectDirField.setText(selected.getAbsolutePath());
            prefs.setLastProjectDir(selected.getAbsolutePath());
            reloadTests();
        }
    }

    private void reloadTests() {
        String dirText = projectDirField.getText().trim();
        if (dirText.isEmpty()) {
            appendLog("プロジェクトフォルダを指定してください。");
            return;
        }
        Path projectDir = Path.of(dirText);
        if (!Files.isDirectory(projectDir)) {
            appendLog("フォルダが存在しません: " + projectDir);
            return;
        }
        prefs.setLastProjectDir(dirText);
        try {
            allTestClasses = engine.scanTests(projectDir);
            rebuildTree();
            int methodCount = allTestClasses.stream().mapToInt(c -> c.getMethods().size()).sum();
            statusLabel.setText(String.format("読込完了: %d クラス / %d テストメソッド", allTestClasses.size(), methodCount));
        } catch (Exception ex) {
            appendLog("テスト読込エラー: " + ex.getMessage());
            statusLabel.setText("読込エラー");
        }
    }

    private void rebuildTree() {
        String query = filterField.getText().trim().toLowerCase(Locale.ROOT);
        rootNode.removeAllChildren();

        for (TestClassInfo cls : allTestClasses) {
            boolean classMatch = query.isEmpty()
                    || cls.getFqcn().toLowerCase(Locale.ROOT).contains(query)
                    || cls.getSimpleClassName().toLowerCase(Locale.ROOT).contains(query);

            List<TestMethodInfo> matchingMethods = new ArrayList<>();
            for (TestMethodInfo m : cls.getMethods()) {
                if (classMatch || m.getMethodName().toLowerCase(Locale.ROOT).contains(query)) {
                    matchingMethods.add(m);
                }
            }

            if (!matchingMethods.isEmpty()) {
                DefaultMutableTreeNode classNode = new DefaultMutableTreeNode(new ClassNodeData(cls));
                for (TestMethodInfo m : matchingMethods) {
                    classNode.add(new DefaultMutableTreeNode(new MethodNodeData(cls, m)));
                }
                rootNode.add(classNode);
            }
        }

        treeModel.reload();
        for (int i = 0; i < testTree.getRowCount(); i++) {
            testTree.expandRow(i);
        }
    }

    private void refreshClasspath() {
        if (busy) return;
        String dirText = projectDirField.getText().trim();
        if (dirText.isEmpty() || !Files.isDirectory(Path.of(dirText))) {
            appendLog("有効なプロジェクトフォルダを指定してください。");
            return;
        }
        setBusy(true);
        statusLabel.setText("cp.txt 生成中...");
        appendLog("--- cp.txt の更新を開始します ---");
        engine.refreshClasspathAsync(
                Path.of(dirText),
                line -> SwingUtilities.invokeLater(() -> appendLog(line)),
                exitCode -> SwingUtilities.invokeLater(() -> {
                    setBusy(false);
                    statusLabel.setText(exitCode == 0 ? "cp.txt 更新完了" : "cp.txt 更新失敗 (終了コード: " + exitCode + ")");
                })
        );
    }

    private void runSelectedNode() {
        if (busy) return;
        TreePath selection = testTree.getSelectionPath();
        if (selection == null) {
            appendLog("実行するテストクラスまたはメソッドを左のツリーから選択してください。");
            return;
        }
        String dirText = projectDirField.getText().trim();
        if (dirText.isEmpty() || !Files.isDirectory(Path.of(dirText))) {
            appendLog("有効なプロジェクトフォルダを指定してください。");
            return;
        }

        DefaultMutableTreeNode node = (DefaultMutableTreeNode) selection.getLastPathComponent();
        Object userObj = node.getUserObject();

        String className;
        String methodName = null;
        if (userObj instanceof ClassNodeData cnd) {
            className = cnd.classInfo.getFqcn();
            statusMap.put(classKey(className), new NodeStatus(TestRunStatus.RUNNING, 0));
            for (TestMethodInfo m : cnd.classInfo.getMethods()) {
                statusMap.put(methodKey(className, m.getMethodName()), new NodeStatus(TestRunStatus.RUNNING, 0));
            }
        } else if (userObj instanceof MethodNodeData mnd) {
            className = mnd.classInfo.getFqcn();
            methodName = mnd.methodInfo.getMethodName();
            statusMap.put(methodKey(className, methodName), new NodeStatus(TestRunStatus.RUNNING, 0));
        } else {
            return;
        }

        prefs.setLastProjectDir(dirText);
        prefs.setLastSystemProperties(sysPropsField.getText().trim());

        refreshTreeNodes();
        logArea.setText("");
        cancelRequested = false;
        setBusy(true);
        cancelButton.setEnabled(true);

        RunnerEngine.RunRequest req = new RunnerEngine.RunRequest(
                Path.of(dirText),
                className,
                methodName,
                fullRecompileCheck.isSelected(),
                sysPropsField.getText().trim()
        );

        final String finalClassName = className;
        final String finalMethodName = methodName;

        engine.runAsync(req, new RunnerEngine.RunCallbacks() {
            @Override
            public void onStatusChanged(String statusText) {
                SwingUtilities.invokeLater(() -> statusLabel.setText(statusText));
            }

            @Override
            public void onLogLine(String line) {
                SwingUtilities.invokeLater(() -> appendLog(line));
            }

            @Override
            public void onTestEvent(TestExecutionEvent event) {
                SwingUtilities.invokeLater(() -> {
                    String mKey = methodKey(event.getClassName(), event.getMethodName());
                    NodeStatus existing = statusMap.get(mKey);
                    // For @ParameterizedTest with multiple invocations, keep FAILED if any invocation failed
                    TestRunStatus nextStatus = event.getStatus();
                    long totalMs = event.getElapsedMs();
                    if (existing != null && existing.status == TestRunStatus.FAILED) {
                        nextStatus = TestRunStatus.FAILED;
                        totalMs += existing.elapsedMs;
                    } else if (existing != null && existing.status == TestRunStatus.PASSED && nextStatus == TestRunStatus.PASSED) {
                        totalMs += existing.elapsedMs;
                    }
                    statusMap.put(mKey, new NodeStatus(nextStatus, totalMs));
                    refreshTreeNodes();
                });
            }

            @Override
            public void onCompleted(RunResult result) {
                SwingUtilities.invokeLater(() -> {
                    if (cancelRequested) {
                        // Reset nodes that were still marked as running when the run was cancelled.
                        statusMap.values().removeIf(s -> s.status == TestRunStatus.RUNNING);
                    } else if (!result.isCompileSuccess()) {
                        if (finalMethodName != null) {
                            statusMap.put(methodKey(finalClassName, finalMethodName), new NodeStatus(TestRunStatus.COMPILE_ERROR, 0));
                        } else {
                            statusMap.put(classKey(finalClassName), new NodeStatus(TestRunStatus.COMPILE_ERROR, 0));
                        }
                    } else if (finalMethodName == null) {
                        TestRunStatus clsStatus = result.getFailedCount() > 0 || result.getErrorMessage() != null
                                ? TestRunStatus.FAILED
                                : (result.getPassedCount() > 0 ? TestRunStatus.PASSED : TestRunStatus.SKIPPED);
                        statusMap.put(classKey(finalClassName), new NodeStatus(clsStatus, result.getExecutionTimeMs()));
                    }
                    refreshTreeNodes();
                    cancelRequested = false;
                    setBusy(false);
                });
            }
        });
    }

    /** Status text changes the cell width, so cached row sizes must be invalidated (otherwise text is cut off with '...'). */
    private void refreshTreeNodes() {
        java.util.Enumeration<?> en = rootNode.depthFirstEnumeration();
        while (en.hasMoreElements()) {
            DefaultMutableTreeNode n = (DefaultMutableTreeNode) en.nextElement();
            treeModel.nodeChanged(n);
        }
        testTree.repaint();
    }

    private void cancelRun() {
        if (!busy) return;
        if (engine.cancelRunning()) {
            cancelRequested = true;
            cancelButton.setEnabled(false);
            statusLabel.setText("キャンセル中...");
            appendLog("--- キャンセルを要求しました (テストスレッドへ割り込み) ---");
        }
    }

    private void setBusy(boolean value) {
        this.busy = value;
        if (!value) cancelButton.setEnabled(false);
        runButton.setEnabled(!value);
        refreshCpButton.setEnabled(!value);
        reloadButton.setEnabled(!value);
    }

    private void appendLog(String line) {
        logArea.append(line + System.lineSeparator());
        logArea.setCaretPosition(logArea.getDocument().getLength());
    }

    private static String classKey(String fqcn) {
        return "C:" + fqcn;
    }

    private static String methodKey(String fqcn, String method) {
        return "M:" + fqcn + "#" + method;
    }

    private record ClassNodeData(TestClassInfo classInfo) {}
    private record MethodNodeData(TestClassInfo classInfo, TestMethodInfo methodInfo) {}
    private record NodeStatus(TestRunStatus status, long elapsedMs) {}

    private class TestTreeCellRenderer extends DefaultTreeCellRenderer {
        @Override
        public Component getTreeCellRendererComponent(JTree tree, Object value, boolean sel,
                                                      boolean expanded, boolean leaf, int row, boolean hasFocus) {
            super.getTreeCellRendererComponent(tree, value, sel, expanded, leaf, row, hasFocus);
            setIcon(null);
            if (!(value instanceof DefaultMutableTreeNode node)) {
                return this;
            }
            Object obj = node.getUserObject();
            if (obj instanceof ClassNodeData cnd) {
                NodeStatus ns = statusMap.get(classKey(cnd.classInfo.getFqcn()));
                applyStatusText(cnd.classInfo.getSimpleClassName() + "  (" + cnd.classInfo.getPackageName() + ")", ns, sel);
                setFont(getFont().deriveFont(Font.BOLD));
            } else if (obj instanceof MethodNodeData mnd) {
                NodeStatus ns = statusMap.get(methodKey(mnd.classInfo.getFqcn(), mnd.methodInfo.getMethodName()));
                String ann = "@Test".equals(mnd.methodInfo.getAnnotationType()) ? "" : " [" + mnd.methodInfo.getAnnotationType() + "]";
                applyStatusText(mnd.methodInfo.getMethodName() + ann, ns, sel);
                setFont(getFont().deriveFont(Font.PLAIN));
            }
            return this;
        }

        private void applyStatusText(String label, NodeStatus ns, boolean selected) {
            if (ns == null || ns.status == TestRunStatus.IDLE) {
                setText("○ " + label);
                if (!selected) setForeground(new Color(70, 70, 70));
                return;
            }
            switch (ns.status) {
                case RUNNING -> {
                    setText("▶ " + label + " (実行中...)");
                    if (!selected) setForeground(new Color(0, 102, 204));
                }
                case PASSED -> {
                    setText("✔ " + label + " (" + ns.elapsedMs + " ms)");
                    if (!selected) setForeground(new Color(22, 130, 56));
                }
                case FAILED -> {
                    setText("✘ " + label + " (" + ns.elapsedMs + " ms)");
                    if (!selected) setForeground(new Color(196, 30, 30));
                }
                case SKIPPED -> {
                    setText("⊘ " + label + " (スキップ)");
                    if (!selected) setForeground(new Color(165, 115, 0));
                }
                case COMPILE_ERROR -> {
                    setText("✘ " + label + " (コンパイルエラー)");
                    if (!selected) setForeground(new Color(196, 30, 30));
                }
                default -> setText("○ " + label);
            }
        }
    }
}
