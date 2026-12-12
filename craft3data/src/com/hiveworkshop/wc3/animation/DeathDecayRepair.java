package com.hiveworkshop.wc3.animation;

import java.util.*;
import java.util.regex.Pattern;

import com.hiveworkshop.wc3.gui.modeledit.UndoAction;
import com.hiveworkshop.wc3.mdl.*;
import com.hiveworkshop.wc3.mdl.v2.timelines.InterpolationType;
import com.hiveworkshop.wc3.util.MathUtils;

/** Replace only local end-of-life visibility. Never change skeletons or shared materials. */
public final class DeathDecayRepair implements UndoAction {
    private static final Pattern END = Pattern.compile("(?i)\\b(death|decay|dissipate)(?=[^a-z]|$)");
    private static final Pattern DECAY = Pattern.compile("(?i)\\bdecay(?=[^a-z]|$)");
    private static final int STEP = 20;
    private final List<Change> edits = new ArrayList<>();
    private final Runnable refresh;
    private boolean applied;

    private static String name(Animation a) {
        return Objects.toString(a.getName(), "").replace('_', ' ');
    }

    public static List<Animation> sequences(EditableModel model) {
        return model.getAnims().stream().filter(a -> END.matcher(name(a)).find())
                .sorted(Comparator.comparingInt(Animation::getStart)).toList();
    }

    private static boolean contains(Animation a, int time) {
        return time >= a.getStart() && time <= a.getEnd();
    }

    private static boolean decay(Animation a) { return DECAY.matcher(name(a)).find(); }

    private static AnimFlag alpha(List<AnimFlag> flags) {
        AnimFlag result = null;
        for (AnimFlag f : flags) {
            if (!"Alpha".equals(f.getName()) && !"Visibility".equals(f.getName())) continue;
            if (result != null) throw new IllegalArgumentException("Duplicate opacity tracks. Resolve them first.");
            result = f;
        }
        return result;
    }

    private static Layer base(Geoset g) {
        Material material = g.getMaterial();
        return material == null || material.getLayers().size() == 0 ? null : material.firstLayer();
    }

    private static double scalar(Object value) {
        if (!(value instanceof Number n) || !Double.isFinite(n.doubleValue()))
            throw new IllegalArgumentException("Invalid alpha key.");
        return n.doubleValue();
    }

    // Each curve is isolated to one sequence. Missing keys must not leak in from the next animation.
    private static final class Curve {
        final NavigableMap<Integer, AnimFlag.Entry> keys = new TreeMap<>();
        final InterpolationType mode;
        final double constant;
        Curve(AnimFlag f, double initial, Animation a) {
            constant = initial < 0 ? 1 : initial;
            mode = f == null ? InterpolationType.LINEAR : f.getInterpTypeAsEnum();
            if (f == null || f.hasGlobalSeq()) return;
            for (int i = 0; i < f.size(); i++) {
                int t = f.getTimes().get(i);
                if (contains(a, t)) keys.put(t, f.getEntry(i));
            }
        }

        double value(int time) {
            if (keys.isEmpty()) return constant;
            var left = keys.floorEntry(time);
            var right = keys.ceilingEntry(time);
            if (left == null) return scalar(keys.firstEntry().getValue().value);
            AnimFlag.Entry l = left.getValue();
            if (right == null || time == l.time || mode == InterpolationType.DONT_INTERP) return scalar(l.value);
            AnimFlag.Entry r = right.getValue();
            double t = (time - l.time) / (double)(r.time - l.time);
            double x = scalar(l.value), y = scalar(r.value);
            return switch (mode) {
                case HERMITE -> MathUtils.hermite(x, scalar(l.outTan), scalar(r.inTan), y, t);
                case BEZIER -> MathUtils.bezier(x, scalar(l.outTan), scalar(r.inTan), y, t);
                default -> x + (y - x) * t;
            };
        }
    }

    private record Opacity(Curve mesh, Curve layer) {
        double value(int t) { return Math.max(0, Math.min(1, mesh.value(t) * layer.value(t))); }
        boolean animated() { return !mesh.keys.isEmpty() || !layer.keys.isEmpty(); }
    }

    private static Opacity opacity(Geoset g, Animation a, Layer shared) {
        GeosetAnim ga = g.getGeosetAnim();
        Layer l = base(g);
        // A shared material already applies its own fade to both geosets.
        if (l == shared) l = null;
        return new Opacity(new Curve(ga == null ? null : alpha(ga.getAnimFlags()),
                ga == null ? 1 : ga.getStaticAlpha(), a),
                new Curve(l == null ? null : alpha(l.getAnims()), l == null ? 1 : l.getStaticAlpha(), a));
    }

    /** Prefer a normally visible part that actually vanishes. A wreck or corpse can do the reverse. */
    public static Geoset suggest(EditableModel model, Collection<Geoset> targets) {
        List<Animation> clips = sequences(model);
        Animation stand = model.getAnims().stream().filter(a -> name(a).trim().equalsIgnoreCase("Stand"))
                .findFirst().orElseGet(() -> model.getAnims().stream().filter(a -> !clips.contains(a))
                        .findFirst().orElse(null));
        Geoset best = null;
        int bestScore = 0;
        for (Geoset g : model.getGeosets()) {
            if (targets.contains(g) || Visibility.corpse(g)) continue;
            try {
                if (stand != null && opacity(g, stand, null).value(stand.getStart()) < 0.5) continue;
                int score = 0;
                for (Animation a : clips) {
                    Opacity curve = opacity(g, a, null);
                    if (!curve.animated()) continue;
                    double start = curve.value(a.getStart()), end = curve.value(a.getEnd());
                    if (end < 0.05) score += start > 0.5 ? 4 : 2;
                    if (start < 0.05 && end > 0.5) score -= 6;
                }
                if (score > bestScore || (score == bestScore && best != null
                        && g.getVertices().size() > best.getVertices().size())) {
                    best = g;
                    bestScore = score;
                }
            } catch (IllegalArgumentException | IndexOutOfBoundsException malformed) {
                // An unrelated, broken reference should not block a generated fade.
            }
        }
        return best;
    }

    /** Null reference generates a fade on Death/Dissipate and hides across all decay clips. */
    public DeathDecayRepair(EditableModel model, Collection<Geoset> targets, Geoset reference,
            int fadeStartPercent, boolean hideAllDecay, Runnable refresh) {
        this.refresh = Objects.requireNonNull(refresh);
        if (targets.isEmpty()) throw new IllegalArgumentException("Choose at least one replacement geoset.");
        if (!model.getGeosets().containsAll(targets) || reference != null &&
                (!model.getGeosets().contains(reference) || targets.contains(reference)))
            throw new IllegalArgumentException("Choose a separate reference on this model.");
        if (fadeStartPercent < 0 || fadeStartPercent > 100) throw new IllegalArgumentException("Invalid fade timing.");
        List<Animation> clips = sequences(model);
        if (clips.isEmpty()) throw new IllegalArgumentException("This model has no Death, Decay or Dissipate sequences.");
        for (Animation a : clips) {
            if (a.getStart() < 0 || a.length() < 0) throw new IllegalArgumentException("Invalid sequence " + a.getName());
            for (Animation other : model.getAnims()) {
                if (other == a || other.getStart() > a.getEnd() || other.getEnd() < a.getStart()) continue;
                if (clips.contains(other) && a.getStart() == other.getStart() && a.getEnd() == other.getEnd()
                        && decay(a) == decay(other)) continue;
                throw new IllegalArgumentException(a.getName() + " overlaps " + other.getName()
                        + ". Separate those intervals before changing visibility.");
            }
        }
        for (Geoset target : new LinkedHashSet<>(targets))
            edits.add(new Change(model, target, reference, clips, fadeStartPercent, hideAllDecay));
    }

    private static void put(NavigableMap<Integer,AnimFlag.Entry> keys, int t, double v, InterpolationType mode) {
        double control = mode == InterpolationType.HERMITE ? 0 : v;
        keys.put(t, new AnimFlag.Entry(t, v, control, control));
    }

    private static void copyCurve(NavigableMap<Integer,AnimFlag.Entry> keys, Animation a, Opacity opacity,
            InterpolationType mode) {
        Curve mesh = opacity.mesh, layer = opacity.layer;
        Curve single = layer.keys.isEmpty() && layer.constant == 1 ? mesh
                : mesh.keys.isEmpty() && mesh.constant == 1 ? layer : null;
        if (single != null && single.mode == mode && !single.keys.isEmpty()) {
            // Preserve exact step times and spline handles when the destination permits it.
            put(keys, a.getStart(), single.value(a.getStart()), mode);
            put(keys, a.getEnd(), single.value(a.getEnd()), mode);
            keys.putAll(single.keys);
            return;
        }
        SortedSet<Integer> times = new TreeSet<>();
        times.add(a.getStart());
        times.add(a.getEnd());
        boolean smooth = false;
        for (Curve curve : List.of(mesh, layer)) {
            for (int t : curve.keys.keySet()) {
                times.add(t);
                if (curve.mode == InterpolationType.DONT_INTERP && t > a.getStart()) times.add(t - 1);
            }
            smooth |= curve.mode != InterpolationType.DONT_INTERP && curve.keys.size() > 1;
        }
        if (smooth) {
            int step = Math.max(STEP, a.length() / 4000);
            for (long t = a.getStart(); t < a.getEnd(); t += step) times.add((int)t);
        }
        for (int t : times) put(keys, t, opacity.value(t), mode);
    }

    private static void fade(NavigableMap<Integer,AnimFlag.Entry> keys, Animation a, int percent,
            double initial, InterpolationType mode) {
        int start = a.getStart(), end = a.getEnd();
        if (start == end) { put(keys, start, 0, mode); return; }
        // Make the part fully invisible just before a non-looping clip stops.
        int finish = end - Math.min(16, a.length() / 10);
        int from = Math.min(finish - 1, start + (int)Math.round(a.length() * (percent / 100.0)));
        put(keys, start, initial, mode);
        put(keys, from, initial, mode);
        if (mode == InterpolationType.DONT_INTERP && percent < 100) {
            int step = Math.max(STEP, (finish - from) / 4000);
            for (long t = (long)from + step; t < finish; t += step)
                put(keys, (int)t, initial * (finish - t) / (finish - from), mode);
        }
        put(keys, finish, 0, mode);
        put(keys, end, 0, mode);
    }

    private static final class Change {
        final EditableModel model, previousParent;
        final Geoset g;
        final GeosetAnim previous, owner;
        final boolean registered;
        final int previousId;
        final double staticAlpha;
        final AnimFlag original, repaired;

        @SuppressWarnings("deprecation")
        Change(EditableModel model, Geoset g, Geoset reference, List<Animation> clips, int percent, boolean hide) {
            this.model = model;
            this.g = g;
            previousParent = g.getParentModel();
            previous = g.getGeosetAnim();
            GeosetAnim found = previous;
            for (GeosetAnim ga : model.getGeosetAnims()) {
                if (ga.getGeoset() != g) continue;
                if (found != null && found != ga) throw new IllegalArgumentException("Conflicting geoset animations.");
                found = ga;
            }
            if (found != null && found.getGeoset() != g)
                throw new IllegalArgumentException("This geoset shares an invalid animation link. Reopen the model first.");
            owner = found != null ? found : new GeosetAnim(g);
            registered = model.contains(owner);
            previousId = owner.getGeosetId();
            staticAlpha = owner.getStaticAlpha();
            original = alpha(owner.getAnimFlags());
            if (original != null && original.hasGlobalSeq())
                throw new IllegalArgumentException(g.getUIName(model) + " uses global opacity. Its global sequence was left intact.");
            InterpolationType mode = InterpolationType.LINEAR;
            if (original != null) mode = original.getInterpTypeAsEnum();
            else if (reference != null) {
                AnimFlag ref = reference.getGeosetAnim() == null ? null : alpha(reference.getGeosetAnim().getAnimFlags());
                if (ref == null && base(reference) != null) ref = alpha(base(reference).getAnims());
                if (ref != null && !ref.hasGlobalSeq()) mode = ref.getInterpTypeAsEnum();
            }
            repaired = AnimFlag.createEmpty2018("Alpha", mode, null);
            NavigableMap<Integer,AnimFlag.Entry> keys = new TreeMap<>();
            double normal = staticAlpha < 0 ? 1 : staticAlpha;
            if (original != null) {
                for (int i = 0; i < original.size(); i++) {
                    int t = original.getTimes().get(i);
                    if (clips.stream().noneMatch(a -> contains(a, t))) keys.put(t, original.getEntry(i));
                }
            }
            // Static alpha stops applying once an animated Alpha track exists.
            for (Animation a : model.getAnims()) {
                if (clips.contains(a)) continue;
                if (keys.subMap(a.getStart(), true, a.getEnd(), true).isEmpty())
                    put(keys, a.getStart(), original == null ? normal : 1, mode);
            }
            for (Animation a : clips) {
                if (decay(a) && (hide || reference == null)) {
                    put(keys, a.getStart(), 0, mode);
                    put(keys, a.getEnd(), 0, mode);
                } else if (reference == null) {
                    fade(keys, a, percent, normal, mode);
                } else {
                    Opacity visible = opacity(reference, a, base(g));
                    if (decay(a) && !visible.animated() && !opacity(reference, a, null).animated()) {
                        // Never let a missing decay track bring the imported driver back.
                        put(keys, a.getStart(), 0, mode);
                        put(keys, a.getEnd(), 0, mode);
                    } else copyCurve(keys, a, visible, mode);
                }
            }
            for (AnimFlag.Entry key : keys.values()) {
                if (repaired.tans()) repaired.addEntry(key.time, scalar(key.value), scalar(key.inTan), scalar(key.outTan));
                else repaired.addEntry(key.time, scalar(key.value));
            }
        }

        @SuppressWarnings("deprecation")
        void install() {
            if (!registered) {
                owner.setGeosetId(model.getGeosetId(g));
                model.add(owner);
            }
            g.setParentModel(model);
            g.setGeosetAnim(owner);
            owner.setStaticAlpha(-1);
            if (original == null) owner.add(repaired);
            else owner.getAnimFlags().set(owner.getAnimFlags().indexOf(original), repaired);
        }

        @SuppressWarnings("deprecation")
        void restore() {
            if (original == null) owner.remove(repaired);
            else owner.getAnimFlags().set(owner.getAnimFlags().indexOf(repaired), original);
            owner.setStaticAlpha(staticAlpha);
            if (!registered) {
                model.remove(owner);
                owner.setGeosetId(previousId);
            }
            g.setGeosetAnim(previous);
            g.setParentModel(previousParent);
        }
    }

    public void preview() {
        if (applied) return;
        int count = 0;
        try {
            for (Change change : edits) { change.install(); count++; }
            applied = true;
        } catch (RuntimeException e) {
            while (count > 0) edits.get(--count).restore();
            throw e;
        }
    }

    public void discard() {
        if (!applied) return;
        for (int i = edits.size() - 1; i >= 0; i--) edits.get(i).restore();
        applied = false;
    }

    @Override public void redo() { preview(); refresh.run(); }
    @Override public void undo() { discard(); refresh.run(); }
    @Override public String actionName() { return "match death and decay visibility"; }
}
