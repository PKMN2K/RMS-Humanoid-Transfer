package com.matrixeater.src;

import java.awt.*;
import java.awt.event.*;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;

import com.hiveworkshop.wc3.animation.HumanoidTransfer;
import com.hiveworkshop.wc3.animation.RigMatcher;
import com.hiveworkshop.wc3.gui.ProgramPreferences;
import com.hiveworkshop.wc3.gui.modeledit.ModelPanel;
import com.hiveworkshop.wc3.gui.modeledit.actions.newsys.ModelStructureChangeListener;
import com.hiveworkshop.wc3.gui.modelviewer.AnimationControllerListener.LoopType;
import com.hiveworkshop.wc3.gui.modelviewer.ControlledAnimationViewer;
import com.hiveworkshop.wc3.mdl.Animation;
import com.hiveworkshop.wc3.mdl.Bone;
import com.hiveworkshop.wc3.mdl.EditableModel;

/** The receiving document is locked by the modal dialog while temporary preview keys are installed. */
final class HumanoidTransferDialog extends JDialog {
    private record Donor(EditableModel model, String label) {
        @Override public String toString() { return label; }
    }
    private record Joint(Bone bone, int index) {
        @Override public String toString() { return bone == null ? "Skip" : index + "   " + bone.getName(); }
    }

    private final ModelPanel receiver;
    private final ModelStructureChangeListener changes;
    private final JComboBox<Donor> donors = new JComboBox<>();
    private final JComboBox<Animation> sequences = new JComboBox<>();
    private final JComboBox<Object> visibility = new JComboBox<>();
    private final JCheckBox align = new JCheckBox("Align rest pose", true);
    private final JCheckBox resize = new JCheckBox("Scale motion", true);
    private final JButton transfer = new JButton("Add animation");
    private final JButton another = new JButton("Add and continue");
    private final JTextArea status = new JTextArea(4, 50);
    private final JLabel mapping = new JLabel("Bone mapping");
    private final Joint skip = new Joint(null, -1);
    private final Map<Bone, Joint> targets = new LinkedHashMap<>();
    private final DefaultTableModel rows = new DefaultTableModel(new String[]{"Donor", "Receiver", "Match"}, 0) {
        @Override public boolean isCellEditable(int row, int column) { return column == 1; }
    };
    private final JTable table = new JTable(rows);
    private final ControlledAnimationViewer viewer;
    private HumanoidTransfer draft;
    private boolean rebuilding;

    static void open(Component owner, ModelPanel receiver, List<ModelPanel> openModels,
            ProgramPreferences prefs, ModelStructureChangeListener changes) {
        if (receiver == null) return;
        try {
            HumanoidTransferDialog dialog = new HumanoidTransferDialog(owner, receiver, openModels, prefs, changes);
            try {
                dialog.setVisible(true);
            } finally {
                dialog.discard();
                dialog.dispose();
            }
        } catch (RuntimeException ex) {
            JOptionPane.showMessageDialog(owner, ex.toString(), "Humanoid transfer", JOptionPane.ERROR_MESSAGE);
        }
    }

    private HumanoidTransferDialog(Component owner, ModelPanel receiver, List<ModelPanel> models,
            ProgramPreferences prefs, ModelStructureChangeListener changes) {
        super(SwingUtilities.getWindowAncestor(owner), "Humanoid Animation Transfer", ModalityType.APPLICATION_MODAL);
        this.receiver = receiver;
        this.changes = changes;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        for (ModelPanel m : models) if (m.getModel() != receiver.getModel()) {
            File file = m.getModel().getFileRef();
            donors.addItem(new Donor(m.getModel(), m.getModel().getName() + (file == null ? "" : "   " + file.getName())));
        }
        JButton browse = new JButton("Browse…");
        browse.addActionListener(e -> browse());
        JPanel source = new JPanel(new BorderLayout(8, 0));
        source.add(new JLabel("Animation donor"), BorderLayout.WEST);
        source.add(donors, BorderLayout.CENTER);
        source.add(browse, BorderLayout.EAST);
        visibility.addItem("Automatic");
        for (Animation a : receiver.getModel().getAnims()) visibility.addItem(a);
        JPanel inputs = new JPanel(new GridLayout(2, 2, 8, 4));
        inputs.add(new JLabel("Animation to transfer"));
        inputs.add(new JLabel("Receiver visibility"));
        inputs.add(sequences);
        inputs.add(visibility);
        JPanel header = new JPanel(new BorderLayout(0, 6));
        header.add(source, BorderLayout.NORTH);
        header.add(inputs, BorderLayout.CENTER);

        JComboBox<Joint> picker = new JComboBox<>();
        picker.addItem(skip);
        for (Bone b : RigMatcher.bones(receiver.getModel())) {
            Joint joint = new Joint(b, targets.size() + 1);
            targets.put(b, joint);
            picker.addItem(joint);
        }
        table.setRowHeight(24);
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        table.getColumnModel().getColumn(1).setCellEditor(new DefaultCellEditor(picker));
        table.getColumnModel().getColumn(2).setPreferredWidth(55);
        table.getColumnModel().getColumn(0).setPreferredWidth(160);
        table.getColumnModel().getColumn(1).setPreferredWidth(160);
        table.setFillsViewportHeight(true);
        JButton reset = new JButton("Auto-match");
        reset.addActionListener(e -> remap());
        JPanel options = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        options.add(align);
        options.add(resize);
        options.add(reset);
        JPanel left = new JPanel(new BorderLayout(0, 6));
        left.add(mapping, BorderLayout.NORTH);
        left.add(new JScrollPane(table), BorderLayout.CENTER);
        left.add(options, BorderLayout.SOUTH);
        left.setMinimumSize(new Dimension(340, 170));

        ControlledAnimationViewer created = null;
        JPanel right = new JPanel(new BorderLayout(0, 6));
        right.add(new JLabel("Live preview    •    " + receiver.getModel().getName()), BorderLayout.NORTH);
        try {
            ProgramPreferences local = new ProgramPreferences();
            local.loadFrom(prefs);
            created = new ControlledAnimationViewer(receiver.getModelViewManager(), local, true);
            created.setLoop(LoopType.ALWAYS_LOOP);
            right.add(created, BorderLayout.CENTER);
        } catch (RuntimeException | LinkageError unavailable) {
            created = null;
            right.add(new JLabel("Preview unavailable. Check playback in RMS."), BorderLayout.CENTER);
        }
        viewer = created;
        if (viewer != null) {
            JButton restart = new JButton("Restart");
            restart.addActionListener(e -> viewer.playAnimation());
            JCheckBox paused = new JCheckBox("Pause");
            paused.addActionListener(e -> viewer.getPerspectiveViewport().setLive(!paused.isSelected()));
            JCheckBox slow = new JCheckBox("Half speed");
            slow.addActionListener(e -> viewer.setSpeed(slow.isSelected() ? 0.5f : 1f));
            JPanel playback = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            playback.add(restart);
            playback.add(paused);
            playback.add(slow);
            right.add(playback, BorderLayout.SOUTH);
        }
        JSplitPane center = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        center.setResizeWeight(0.54);
        center.setDividerLocation(470);

        status.setLineWrap(true);
        status.setWrapStyleWord(true);
        status.setEditable(false);
        status.setFont(mapping.getFont());
        JButton close = new JButton("Close");
        close.addActionListener(e -> dispose());
        transfer.addActionListener(e -> commit(false));
        another.addActionListener(e -> commit(true));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(close);
        buttons.add(another);
        buttons.add(transfer);
        JPanel footer = new JPanel(new BorderLayout(0, 6));
        footer.add(new JScrollPane(status), BorderLayout.CENTER);
        footer.add(buttons, BorderLayout.SOUTH);
        JPanel root = new JPanel(new BorderLayout(8, 10));
        root.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));
        root.add(header, BorderLayout.NORTH);
        root.add(center, BorderLayout.CENTER);
        root.add(footer, BorderLayout.SOUTH);
        setContentPane(root);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        Rectangle screen = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(990, screen.width), Math.min(690, screen.height));
        setLocationRelativeTo(owner);
        selectDonor();
        donors.addActionListener(e -> selectDonor());
        sequences.addActionListener(e -> refresh());
        visibility.addActionListener(e -> refresh());
        align.addActionListener(e -> refresh());
        resize.addActionListener(e -> refresh());
        rows.addTableModelListener(e -> {
            if (!rebuilding && e.getColumn() == 1) {
                rows.setValueAt("Manual", e.getFirstRow(), 2);
                refresh();
            }
        });
    }

    private void browse() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("Warcraft III models (*.mdx, *.mdl)", "mdx", "mdl"));
        chooser.setAcceptAllFileFilterUsed(false);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            File file = chooser.getSelectedFile();
            EditableModel model = EditableModel.read(file);
            if (model == null) throw new IllegalArgumentException("Could not read this model.");
            Donor donor = new Donor(model, file.getName());
            donors.addItem(donor);
            donors.setSelectedItem(donor);
        } catch (RuntimeException ex) {
            JOptionPane.showMessageDialog(this, ex.toString(), "Cannot load donor", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void selectDonor() {
        rebuilding = true;
        sequences.removeAllItems();
        Donor donor = (Donor)donors.getSelectedItem();
        if (donor != null) for (Animation a : donor.model.getAnims()) sequences.addItem(a);
        rebuilding = false;
        remap();
    }

    private void remap() {
        rebuilding = true;
        if (table.isEditing()) table.getCellEditor().cancelCellEditing();
        rows.setRowCount(0);
        Donor donor = (Donor)donors.getSelectedItem();
        if (donor != null) {
            var matches = RigMatcher.match(donor.model, receiver.getModel());
            for (Bone b : RigMatcher.bones(donor.model)) {
                var match = matches.get(b);
                rows.addRow(new Object[]{new Joint(b, rows.getRowCount()+1),
                        match == null ? skip : targets.get(match.target()), match == null ? "Unmatched" : match.reason()});
            }
        }
        rebuilding = false;
        refresh();
    }

    private void discard() {
        if (draft != null) {
            draft.cancelPreview();
            draft = null;
        }
    }

    private void refresh() {
        if (rebuilding) return;
        discard();
        another.setEnabled(false);
        transfer.setEnabled(false);
        try {
            Donor donor = (Donor)donors.getSelectedItem();
            if (donor == null) { status.setText("Browse for a donor or open a second model in RMS."); return; }
            Animation clip = (Animation) sequences.getSelectedItem();
            if (clip == null) { status.setText("This donor has no animations. Choose another model."); return; }
            Map<Bone,Bone> pairs = new LinkedHashMap<>();
            for (int i = 0; i < rows.getRowCount(); i++) {
                Joint target = (Joint)rows.getValueAt(i, 1);
                if (target.bone != null) pairs.put(((Joint)rows.getValueAt(i, 0)).bone, target.bone);
            }
            mapping.setText(pairs.size() + " / " + rows.getRowCount() + " matched    •    Edit the Receiver column to adjust");
            Animation reference = visibility.getSelectedItem() instanceof Animation a ? a : null;
            draft = new HumanoidTransfer(donor.model, receiver.getModel(), clip, pairs, reference,
                    align.isSelected(), resize.isSelected(), changes);
            draft.preview();
            if (viewer != null) viewer.setAnimation(draft.animation());
            status.setText(draft.report());
            status.setCaretPosition(0);
            another.setEnabled(true);
            transfer.setEnabled(true);
        } catch (RuntimeException ex) {
            discard();
            status.setText("Cannot preview this selection. " + ex.getMessage());
        } finally {
            if (draft == null && viewer != null) viewer.setAnimation(null);
        }
    }

    private void commit(boolean keepOpen) {
        if (table.isEditing() && !table.getCellEditor().stopCellEditing()) return;
        if (draft == null) return;
        HumanoidTransfer accepted = draft;
        draft = null;
        try {
            accepted.redo();
            receiver.getUndoManager().pushAction(accepted);
            receiver.getAnimationController().setCurrentAnimation(accepted.animation());
        } catch (RuntimeException ex) {
            JOptionPane.showMessageDialog(this, ex.toString(), "Transfer error", JOptionPane.ERROR_MESSAGE);
            dispose();
            return;
        }
        if (!keepOpen) { dispose(); return; }
        rebuilding = true;
        visibility.addItem(accepted.animation());
        sequences.setSelectedIndex((sequences.getSelectedIndex() + 1) % sequences.getItemCount());
        rebuilding = false;
        refresh();
    }
}
