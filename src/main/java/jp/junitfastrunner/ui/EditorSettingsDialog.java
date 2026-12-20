package jp.junitfastrunner.ui;

import com.formdev.flatlaf.FlatClientProperties;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.io.File;

/**
 * Dialog for configuring up to {@link UserPreferences#EDITOR_SLOTS} external editors.
 */
public class EditorSettingsDialog extends JDialog {

    private final UserPreferences prefs;
    private final JTextField[] nameFields = new JTextField[UserPreferences.EDITOR_SLOTS];
    private final JTextField[] commandFields = new JTextField[UserPreferences.EDITOR_SLOTS];
    private final JTextField[] argsFields = new JTextField[UserPreferences.EDITOR_SLOTS];
    private boolean saved = false;

    public EditorSettingsDialog(Frame owner, UserPreferences prefs) {
        super(owner, "外部エディタ設定", true);
        this.prefs = prefs;

        JPanel root = new JPanel(new BorderLayout(0, 8));
        root.setBorder(new EmptyBorder(10, 12, 10, 12));

        JPanel editorsPanel = new JPanel();
        editorsPanel.setLayout(new BoxLayout(editorsPanel, BoxLayout.Y_AXIS));
        for (int i = 0; i < UserPreferences.EDITOR_SLOTS; i++) {
            editorsPanel.add(buildEditorPanel(i));
            editorsPanel.add(Box.createVerticalStrut(6));
        }
        root.add(editorsPanel, BorderLayout.CENTER);

        JLabel hint = new JLabel("<html>引数テンプレートで使える変数: <b>{file}</b> = ファイルのフルパス、<b>{line}</b> = 行番号 (クラスは 1)。"
                + "空欄なら {file} のみ。<br>"
                + "例) VS Code: <code>code</code> / <code>-g {file}:{line}</code>　"
                + "Notepad++: <code>notepad++.exe</code> / <code>-n{line} {file}</code><br>"
                + "IntelliJ IDEA: <code>idea64.exe</code> / <code>--line {line} {file}</code>　"
                + "サクラエディタ: <code>sakura.exe</code> / <code>-Y={line} {file}</code></html>");
        hint.setForeground(UIManager.getColor("Label.disabledForeground"));

        JPanel south = new JPanel(new BorderLayout());
        south.add(hint, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        JButton okButton = new JButton("OK");
        JButton cancelButton = new JButton("キャンセル");
        buttons.add(okButton);
        buttons.add(cancelButton);
        JPanel southWrap = new JPanel(new BorderLayout(0, 8));
        southWrap.add(south, BorderLayout.CENTER);
        southWrap.add(buttons, BorderLayout.SOUTH);
        root.add(southWrap, BorderLayout.SOUTH);

        okButton.addActionListener(e -> {
            save();
            saved = true;
            dispose();
        });
        cancelButton.addActionListener(e -> dispose());
        getRootPane().setDefaultButton(okButton);
        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke("ESCAPE"), JComponent.WHEN_IN_FOCUSED_WINDOW);

        setContentPane(root);
        pack();
        setMinimumSize(new Dimension(760, getHeight()));
        setLocationRelativeTo(owner);
    }

    private JPanel buildEditorPanel(int index) {
        ExternalEditor current = prefs.getEditor(index);

        JPanel panel = new JPanel(new GridBagLayout());
        panel.setBorder(BorderFactory.createTitledBorder("エディタ " + (index + 1)));
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(2, 6, 2, 6);
        gc.fill = GridBagConstraints.HORIZONTAL;

        nameFields[index] = new JTextField(current.name());
        nameFields[index].putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "メニューに表示する名前 (空欄なら実行ファイル名)");
        commandFields[index] = new JTextField(current.command());
        commandFields[index].putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, "実行ファイルのパス、または PATH 上のコマンド名 (空欄なら無効)");
        argsFields[index] = new JTextField(current.args());
        argsFields[index].putClientProperty(FlatClientProperties.PLACEHOLDER_TEXT, ExternalEditor.DEFAULT_ARGS);

        gc.gridy = 0; gc.gridx = 0; gc.weightx = 0;
        panel.add(new JLabel("名前:"), gc);
        gc.gridx = 1; gc.weightx = 1.0; gc.gridwidth = 2;
        panel.add(nameFields[index], gc);

        gc.gridy = 1; gc.gridx = 0; gc.weightx = 0; gc.gridwidth = 1;
        panel.add(new JLabel("実行ファイル:"), gc);
        gc.gridx = 1; gc.weightx = 1.0;
        panel.add(commandFields[index], gc);
        gc.gridx = 2; gc.weightx = 0;
        JButton browse = new JButton("参照...");
        browse.addActionListener(e -> browseCommand(index));
        panel.add(browse, gc);

        gc.gridy = 2; gc.gridx = 0; gc.weightx = 0;
        panel.add(new JLabel("引数:"), gc);
        gc.gridx = 1; gc.weightx = 1.0; gc.gridwidth = 2;
        panel.add(argsFields[index], gc);

        return panel;
    }

    private void browseCommand(int index) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("エディタの実行ファイルを選択");
        String cur = commandFields[index].getText().trim();
        if (!cur.isEmpty()) {
            File f = new File(cur);
            File dir = f.isDirectory() ? f : f.getParentFile();
            if (dir != null && dir.isDirectory()) {
                chooser.setCurrentDirectory(dir);
            }
        }
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            commandFields[index].setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    private void save() {
        for (int i = 0; i < UserPreferences.EDITOR_SLOTS; i++) {
            prefs.setEditor(i, new ExternalEditor(
                    nameFields[i].getText(), commandFields[i].getText(), argsFields[i].getText()));
        }
    }

    /** @return true if the user confirmed with OK. */
    public boolean showDialog() {
        setVisible(true);
        return saved;
    }
}
