package com.hiveworkshop.wc3.animation;

import java.util.*;
import com.hiveworkshop.wc3.gui.modeledit.UndoAction;
import com.hiveworkshop.wc3.gui.modeledit.actions.newsys.ModelStructureChangeListener;
import com.hiveworkshop.wc3.mdl.*;
import com.hiveworkshop.wc3.mdl.EventObject;
import com.hiveworkshop.wc3.mdl.v2.timelines.InterpolationType;

/** One reversible append. Construction is read-only, including for preview. */
public final class HumanoidTransfer implements UndoAction {
    final EditableModel target;
    private final Animation output;
    private final Animation template;
    private final ModelStructureChangeListener changes;
    private final List<Runnable> apply = new ArrayList<>(), revert = new ArrayList<>();
    private final Set<String> warnings = new LinkedHashSet<>();
    int channels, folded, visibility;
    double scale;
    private boolean active;

    public HumanoidTransfer(EditableModel source, EditableModel target, Animation clip, Map<Bone,Bone> pairs,
            Animation visibilityOverride, boolean align, boolean resize, ModelStructureChangeListener changes) {
        if (source == target || !source.getAnims().contains(clip) || pairs.isEmpty())
            throw new IllegalArgumentException("Choose a donor sequence and at least one bone pair.");
        if (!RigMatcher.bones(source).containsAll(pairs.keySet()) || !RigMatcher.bones(target).containsAll(pairs.values())
                || new HashSet<>(pairs.values()).size() != pairs.size())
            throw new IllegalArgumentException("Assign each receiver bone to only one donor.");
        if (visibilityOverride != null && !target.getAnims().contains(visibilityOverride))
            throw new IllegalArgumentException("Visibility must come from the receiving model.");
        this.target = target;
        this.changes = changes;
        template = visibilityOverride != null ? visibilityOverride : Visibility.choose(target, clip);
        long start = lastKey(target) + 300L;
        if (clip.getStart() < 0 || clip.length() <= 0 || start + clip.length() > Integer.MAX_VALUE)
            throw new IllegalArgumentException("Invalid source duration or insufficient timeline space.");
        Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Animation a : target.getAnims()) names.add(a.getName());
        String name = clip.getName();
        for (int n = 2; names.contains(name); n++) name = clip.getName() + " " + n;
        if (name.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 79)
            throw new IllegalArgumentException("Shorten the donor animation name to fit MDX.");
        output = new Animation(name, (int)start, (int)start + clip.length());
        output.setTags(new ArrayList<>(clip.getTags()));
        ExtLog bounds = template == null ? null : template.getExtents();
        if (bounds == null) bounds = target.getExtents();
        if (bounds != null) output.setExtents(copyBounds(bounds));
        for (Geoset g : target.getGeosets()) {
            if (g.getAnims().size() == target.getAnimsSize()) {
                ExtLog ext = g.getExtents();
                if (template != null) ext = g.getAnim(target.getAnims().indexOf(template)).getExtents();
                Animation bound = new Animation(copyBounds(ext != null ? ext : output.getExtents()));
                stage(() -> g.add(bound), () -> g.getAnims().remove(bound));
            } else if (!g.getAnims().isEmpty()) warn("Some geoset bounds were already out of sync.");
        }
        Motion.bake(this, clip, pairs, align, resize);
        Visibility.apply(this, clip, template, visibilityOverride != null);
        if (channels == 0 && visibility == 0)
            throw new IllegalArgumentException("No transferable motion or visibility. Check the mapping and global tracks.");
        if (channels == 0) warn("Visibility only. No effective local skeletal motion.");
        stage(() -> target.add(output), () -> target.remove(output));
    }

    private static ExtLog copyBounds(ExtLog e) {
        return new ExtLog(e.getMinimumExtent() == null ? null : new Vertex(e.getMinimumExtent()),
                e.getMaximumExtent() == null ? null : new Vertex(e.getMaximumExtent()), e.getBoundsRadius());
    }

    private static int lastKey(EditableModel m) {
        int end = m.animTrackEnd();
        for (AnimFlag f : m.getAllAnimFlags()) {
            if (!f.hasGlobalSeq()) for (int t : f.getTimes()) end = Math.max(end, t);
        }
        for (IdObject o : m.getIdObjects()) if (o instanceof EventObject e)
            for (int t : e.getEventTrack()) end = Math.max(end, t);
        return end;
    }

    void stage(Runnable doIt, Runnable undoIt) {
        apply.add(doIt);
        revert.add(undoIt);
    }

    void warn(String text) { warnings.add(text); }
    public Animation animation() { return output; }
    public String report() {
        return String.format(Locale.ROOT, "%s   •   %d motion tracks   •   %d folded parents   •   %.2f× translation%n"
                + "Visibility from %s   •   %d tracks", output.getName(), channels, folded, scale,
                template == null ? "defaults" : template.getName(), visibility)
                + (warnings.isEmpty() ? "" : "\n" + String.join(" ", warnings));
    }

    void motion(Bone bone, AnimFlag baked) {
        AnimFlag dest = null;
        for (AnimFlag f : bone.getAnimFlags()) {
            if (!f.getName().equals(baked.getName())) continue;
            if (f.hasGlobalSeq() || dest != null) {
                warn("Kept global or duplicate receiver channels on " + bone.getName() + ".");
                return;
            }
            dest = f;
        }
        if (dest == null) {
            install(bone, baked);
        } else {
            // A WC3 track has a single interpolation mode for every sequence. Keep the receiver's
            // mode and construct compatible tangents only for the newly baked samples.
            AnimFlag delta = AnimFlag.buildEmptyFrom(dest);
            for (int i = 0; i < baked.size(); i++)
                sample(delta, baked.getTimes().get(i), baked.getValues().get(i));
            append(dest, delta);
        }
        channels++;
    }

    static void sample(AnimFlag delta, int time, Object value) {
        if (!delta.tans()) {
            delta.addEntry(time, value);
            return;
        }
        Object control = value;
        if (delta.getInterpTypeAsEnum() == InterpolationType.HERMITE && !(value instanceof QuaternionRotation))
            control = value instanceof Vertex ? new Vertex(0,0,0) : Double.valueOf(0);
        delta.addEntry(time, value, AnimFlag.cloneValue(control), AnimFlag.cloneValue(control));
    }

    void install(TimelineContainer owner, AnimFlag flag) {
        stage(() -> owner.add(flag), () -> owner.remove(flag));
    }

    void append(AnimFlag dest, AnimFlag delta) {
        if (delta.size() == 0) return;
        int oldSize = dest.size();
        if (dest.getValues().size() != oldSize || dest.tans() &&
                (dest.getInTans().size() != oldSize || dest.getOutTans().size() != oldSize))
            throw new IllegalArgumentException("Malformed receiver timeline " + dest.getName());
        stage(() -> {
            for (int i = 0; i < delta.size(); i++) {
                AnimFlag.Entry e = delta.getEntry(i);
                if (dest.tans()) dest.addEntry(e.time, e.value, e.inTan, e.outTan);
                else dest.addEntry(e.time, e.value);
            }
        }, () -> {
            while (dest.size() > oldSize) dest.deleteAt(dest.size()-1);
        });
    }

    /** Preview is modal and reversible. It does not notify the editor or touch its undo stack. */
    public void preview() {
        if (active) return;
        int applied = 0;
        try {
            for (Runnable r : apply) { r.run(); applied++; }
            active = true;
        } catch (RuntimeException ex) {
            while (applied > 0) revert.get(--applied).run();
            throw ex;
        }
    }

    public void cancelPreview() {
        if (!active) return;
        for (int i = revert.size()-1; i >= 0; i--) revert.get(i).run();
        active = false;
    }

    @Override public void redo() {
        preview();
        try {
            changes.animationsAdded(List.of(output));
        } catch (RuntimeException error) {
            cancelPreview();
            throw error;
        }
    }
    @Override public void undo() {
        cancelPreview();
        changes.animationsRemoved(List.of(output));
    }
    @Override public String actionName() { return "transfer " + output.getName(); }
}
