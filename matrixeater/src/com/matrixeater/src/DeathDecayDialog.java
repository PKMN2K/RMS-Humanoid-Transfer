package com.matrixeater.src;

import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;

import com.hiveworkshop.wc3.animation.DeathDecayRepair;
import com.hiveworkshop.wc3.gui.ProgramPreferences;
import com.hiveworkshop.wc3.gui.modeledit.ModelPanel;
import com.hiveworkshop.wc3.gui.modelviewer.AnimationControllerListener.LoopType;
import com.hiveworkshop.wc3.gui.modelviewer.ControlledAnimationViewer;
import com.hiveworkshop.wc3.mdl.*;

/** A modal preview keeps the live document locked until the temporary edit is accepted or removed. */
final class DeathDecayDialog extends JDialog {
    private record Reference(Geoset mesh, String label) {
        @Override public String toString() { return label; }
    }

    private final ModelPanel panel;
    private final EditableModel model;
    private final Runnable refresh;
    private final List<Animation> clips;
    private final Set<Geoset> partial = new HashSet<>();
    private final JComboBox<Object> source = new JComboBox<>();
    private final JComboBox<Animation> playback = new JComboBox<>();
    private final JCheckBox hide = new JCheckBox("Hide throughout every Decay sequence");
    private final JSpinner timing = new JSpinner(new SpinnerNumberModel(80, 0, 100, 5));
    private final JCheckBox before = new JCheckBox("Show original");
    private final JButton apply = new JButton("Apply to selected parts");
    private final JTextArea info = new JTextArea(3, 46);
    private final DefaultTableModel rows = new DefaultTableModel(new String[]{"Apply", "Geoset / texture", "Selection"}, 0) {
        @Override public Class<?> getColumnClass(int c) { return c == 0 ? Boolean.class : String.class; }
        @Override public boolean isCellEditable(int r, int c) { return c == 0; }
    };
    private final ControlledAnimationViewer viewer;
    private DeathDecayRepair pending;

    static void open(Component parent, ModelPanel panel, Runnable refresh) {
        if (DeathDecayRepair.sequences(panel.getModel()).isEmpty() || panel.getModel().getGeosets().isEmpty()) {
            JOptionPane.showMessageDialog(parent, "Open a model with geosets and a Death, Decay or Dissipate animation.");
            return;
        }
        DeathDecayDialog d = new DeathDecayDialog(parent, panel, refresh);
        try {
            d.updatePreview();
            d.setVisible(true);
        } finally {
            d.revert();
            d.dispose();
        }
    }

    private static String label(EditableModel model, Geoset g) {
        String label = g.getUIName(model);
        if (g.getMaterial() == null || g.getMaterial().getLayers().size() == 0) return label;
        Bitmap texture = g.getMaterial().firstLayer().firstTexture();
        if (texture == null || texture.getPath() == null || texture.getPath().isEmpty()) return label;
        String path = texture.getPath().replace('\\', '/');
        return label + "   " + path.substring(path.lastIndexOf('/')+1);
    }

    private DeathDecayDialog(Component parent, ModelPanel panel, Runnable refresh) {
        super(SwingUtilities.getWindowAncestor(parent), "Match Death and Decay", ModalityType.APPLICATION_MODAL);
        this.panel = panel;
        model = panel.getModel();
        this.refresh = refresh;
        clips = DeathDecayRepair.sequences(model);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        Set<Vertex> selected = Collections.newSetFromMap(new IdentityHashMap<>());
        selected.addAll(panel.getModelEditorManager().getSelectionView().getSelectedVertices());
        source.addItem("Automatic — find a fading vehicle part");
        source.addItem("Fade on Death, hide during Decay");
        for (Geoset g : model.getGeosets()) {
            int count = 0;
            for (GeosetVertex v : g.getVertices()) if (selected.contains(v)) count++;
            boolean partly = count > 0 && count < g.getVertices().size();
            if (partly) partial.add(g);
            rows.addRow(new Object[]{count > 0, label(model,g), partly ? "Partial" : count > 0 ? "Whole" : ""});
            source.addItem(new Reference(g, "Follow " + label(model,g)));
        }
        JTable table = new JTable(rows);
        table.setRowHeight(24);
        table.setFillsViewportHeight(true);
        table.getColumnModel().getColumn(0).setMaxWidth(60);
        table.getColumnModel().getColumn(2).setMaxWidth(90);
        JPanel left = new JPanel(new BorderLayout(6, 8));
        left.add(new JLabel("Check the replacement parts, such as the driver's torso and head."), BorderLayout.NORTH);
        left.add(new JScrollPane(table), BorderLayout.CENTER);
        JPanel options = new JPanel(new GridLayout(4,1,0,4));
        options.add(new JLabel("Visibility timing"));
        options.add(source);
        options.add(hide);
        JPanel fade = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        fade.add(new JLabel("Start generated fade at"));
        fade.add(timing);
        fade.add(new JLabel("% of Death or Dissipate"));
        options.add(fade);
        left.add(options, BorderLayout.SOUTH);

        JPanel right = new JPanel(new BorderLayout(6, 8));
        for (Animation a : clips) playback.addItem(a);
        for (Animation a : model.getAnims()) if (!clips.contains(a)) playback.addItem(a);
        right.add(playback, BorderLayout.NORTH);
        ControlledAnimationViewer preview = null;
        try {
            preview = new ControlledAnimationViewer(panel.getModelViewManager(), new ProgramPreferences(), true);
            preview.setLoop(LoopType.ALWAYS_LOOP);
            right.add(preview, BorderLayout.CENTER);
        } catch (RuntimeException | LinkageError ex) {
            preview = null;
            right.add(new JLabel("Preview unavailable. Check playback in RMS after applying."), BorderLayout.CENTER);
        }
        viewer = preview;
        JButton replay = new JButton("Restart");
        replay.addActionListener(e -> { if (viewer != null) viewer.playAnimation(); });
        JCheckBox slower = new JCheckBox("Half speed");
        slower.addActionListener(e -> { if (viewer != null) viewer.setSpeed(slower.isSelected() ? 0.5f : 1); });
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        controls.add(replay);
        controls.add(slower);
        controls.add(before);
        right.add(controls, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setDividerLocation(450);
        split.setResizeWeight(0.52);
        info.setLineWrap(true);
        info.setWrapStyleWord(true);
        info.setEditable(false);
        info.setFont(table.getFont());
        JButton cancel = new JButton("Cancel");
        cancel.addActionListener(e -> dispose());
        apply.addActionListener(e -> accept());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(cancel);
        buttons.add(apply);
        JPanel bottom = new JPanel(new BorderLayout(6, 6));
        bottom.add(new JScrollPane(info), BorderLayout.CENTER);
        bottom.add(buttons, BorderLayout.SOUTH);
        JPanel root = new JPanel(new BorderLayout(8, 12));
        root.setBorder(BorderFactory.createEmptyBorder(12,12,12,12));
        root.add(split, BorderLayout.CENTER);
        root.add(bottom, BorderLayout.SOUTH);
        setContentPane(root);
        getRootPane().registerKeyboardAction(e -> dispose(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        Rectangle area = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(970, area.width), Math.min(640, area.height));
        setLocationRelativeTo(parent);
        rows.addTableModelListener(e -> updatePreview());
        source.addActionListener(e -> updatePreview());
        hide.addActionListener(e -> updatePreview());
        timing.addChangeListener(e -> updatePreview());
        before.addActionListener(e -> updatePreview());
        playback.addActionListener(e -> play());
    }

    private List<Geoset> targets() {
        List<Geoset> result = new ArrayList<>();
        for (int i=0; i<rows.getRowCount(); i++)
            if (Boolean.TRUE.equals(rows.getValueAt(i,0))) result.add(model.getGeoset(i));
        return result;
    }

    private void play() {
        if (viewer != null) viewer.setAnimation((Animation)playback.getSelectedItem());
    }

    private void revert() {
        if (pending != null) pending.discard();
        pending = null;
    }

    private void updatePreview() {
        revert();
        apply.setEnabled(false);
        try {
            List<Geoset> targets = targets();
            Geoset ref = source.getSelectedItem() instanceof Reference item ? item.mesh() :
                    source.getSelectedIndex() == 0 ? DeathDecayRepair.suggest(model, targets) : null;
            timing.setEnabled(ref == null);
            hide.setEnabled(ref != null);
            pending = new DeathDecayRepair(model, targets, ref, (Integer)timing.getValue(), hide.isSelected(), refresh);
            if (!before.isSelected()) pending.preview();
            String detail = ref == null ? "Generated fade with all Decay sequences hidden."
                    : "Following " + label(model,ref) + "." + (hide.isSelected() ? " All Decay sequences hidden." : "");
            String warning = Collections.disjoint(partial, targets) ? "" :
                    "\nPartial selection. Visibility affects the whole geoset. Split shared geometry first.";
            info.setText(targets.size() + " part(s)   •   " + clips.size() + " animation(s)   •   " + detail + warning);
            apply.setEnabled(!before.isSelected());
        } catch (RuntimeException e) {
            revert();
            info.setText("Cannot apply. " + e.getMessage());
        }
        info.setCaretPosition(0);
        play();
    }

    private void accept() {
        try { timing.commitEdit(); }
        catch (java.text.ParseException e) { info.setText("Enter a fade start between 0 and 100."); return; }
        if (pending == null || before.isSelected()) return;
        if (!Collections.disjoint(partial, targets()) && JOptionPane.showConfirmDialog(this,
                "A selected part includes only some vertices of a geoset. Change the entire geoset?\n"
                + "To isolate just the driver, cancel and use Split Geoset on its faces first.",
                "Whole geoset visibility", JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE)
                != JOptionPane.OK_OPTION) return;
        DeathDecayRepair action = pending;
        try {
            action.redo();
        } catch (RuntimeException e) {
            revert();
            info.setText("Could not update the editor. " + e.getMessage());
            apply.setEnabled(false);
            return;
        }
        pending = null;
        panel.getUndoManager().pushAction(action);
        panel.getAnimationController().setCurrentAnimation((Animation)playback.getSelectedItem());
        dispose();
    }
}
