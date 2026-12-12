package com.hiveworkshop.wc3.animation;

import java.util.*;

import com.hiveworkshop.wc3.gui.modelviewer.AnimatedRenderEnvironment;
import com.hiveworkshop.wc3.mdl.*;
import com.hiveworkshop.wc3.mdl.v2.timelines.InterpolationType;

/** Bake the donor's world-space orientation, then solve local keys in the receiving hierarchy. */
final class Motion {
    private static final double EPS = 1e-8;

    private record V(double x, double y, double z) {
        static final V ZERO = new V(0, 0, 0), ONE = new V(1, 1, 1);
        V(Vertex v) { this(v.x, v.y, v.z); }
        V {
            if (!Double.isFinite(x + y + z)) throw new IllegalArgumentException("Non-finite pivot or transform");
        }
        V add(V v) { return new V(x + v.x, y + v.y, z + v.z); }
        V sub(V v) { return add(v.times(-1)); }
        V times(double k) { return new V(x * k, y * k, z * k); }
        V mul(V v) { return new V(x * v.x, y * v.y, z * v.z); }
        V div(V v, double fallback) {
            return new V(Math.abs(v.x) < EPS ? fallback : x / v.x, Math.abs(v.y) < EPS ? fallback : y / v.y,
                    Math.abs(v.z) < EPS ? fallback : z / v.z);
        }
        double dot(V v) { return x * v.x + y * v.y + z * v.z; }
        double length() { return Math.sqrt(dot(this)); }
        V cross(V v) { return new V(y * v.z - z * v.y, z * v.x - x * v.z, x * v.y - y * v.x); }
        Vertex vertex() { return new Vertex(x, y, z); }
    }

    private record Q(double x, double y, double z, double w) {
        static final Q I = new Q(0, 0, 0, 1);
        Q(QuaternionRotation q) { this(q.a, q.b, q.c, q.d); }
        Q {
            double norm = Math.sqrt(x*x + y*y + z*z + w*w);
            if (!Double.isFinite(norm) || norm < EPS) throw new IllegalArgumentException("Invalid rotation key");
            x /= norm; y /= norm; z /= norm; w /= norm;
        }
        static Q between(V a, V b) {
            if (a.length() < EPS || b.length() < EPS) return I;
            a = a.times(1 / a.length());
            b = b.times(1 / b.length());
            V v = a.cross(b);
            if (a.dot(b) < -1 + EPS) {
                v = a.cross(Math.abs(a.x) < 0.9 ? new V(1,0,0) : new V(0,1,0));
                return new Q(v.x, v.y, v.z, 0);
            }
            return new Q(v.x, v.y, v.z, 1 + a.dot(b));
        }
        Q inverse() { return new Q(-x, -y, -z, w); }
        Q mul(Q b) {
            return new Q(w*b.x + x*b.w + y*b.z - z*b.y, w*b.y - x*b.z + y*b.w + z*b.x,
                    w*b.z + x*b.y - y*b.x + z*b.w, w*b.w - x*b.x - y*b.y - z*b.z);
        }
        V rotate(V v) {
            V axis = new V(x, y, z);
            V t = axis.cross(v).times(2);
            return v.add(t.times(w)).add(axis.cross(t));
        }
        QuaternionRotation rotation(Q previous) {
            int sign = x*previous.x + y*previous.y + z*previous.z + w*previous.w < 0 ? -1 : 1;
            return new QuaternionRotation(sign*x, sign*y, sign*z, sign*w);
        }
    }

    private record Pose(Q rotation, V displacement, V scale) {
        static final Pose ID = new Pose(Q.I, V.ZERO, V.ONE);
        Pose relativeTo(Pose p, boolean inheritScale) {
            return new Pose(p.rotation.inverse().mul(rotation),
                    p.rotation.inverse().rotate(displacement.sub(p.displacement)).div(p.scale, 0),
                    inheritScale ? scale.div(p.scale, 1) : scale);
        }
    }

    private record Clock(Animation clip, int time) implements AnimatedRenderEnvironment {
        public int getAnimationTime() { return time - clip.getStart(); }
        public Animation getCurrentAnimation() { return clip; }
        public int getGlobalSeqTime(int length) { return 0; }
    }

    // Restrict interpolation to the chosen interval, even if neighbouring sequences share the timeline.
    private static final class Channel {
        final AnimFlag clip;
        Channel(AnimFlag original, Animation a, SortedSet<Integer> times) {
            clip = AnimFlag.createEmpty2018(original.getName(), original.getInterpTypeAsEnum(), null);
            for (int i = 0; i < original.size(); i++) {
                int t = original.getTimes().get(i);
                if (t < a.getStart() || t > a.getEnd()) continue;
                if (clip.size() > 0 && t == last()) clip.deleteAt(clip.size() - 1);
                if (clip.size() > 0 && t < last()) throw new IllegalArgumentException("Unsorted source keys");
                AnimFlag.Entry e = original.getEntry(i);
                if (clip.tans()) clip.addEntry(t, e.value, e.inTan, e.outTan);
                else clip.addEntry(t, e.value);
                times.add(t);
                if (original.getInterpTypeAsEnum() == InterpolationType.DONT_INTERP && t > a.getStart()) times.add(t-1);
            }
        }
        int last() { return clip.getTimes().get(clip.size()-1); }
        Object at(Clock c) {
            if (c.time <= clip.getTimes().get(0)) return clip.getValues().get(0);
            if (c.time >= last()) return clip.getValues().get(clip.size()-1);
            return clip.interpolateAt(c);
        }
    }

    private static List<IdObject> hierarchy(Collection<Bone> endpoints) {
        Set<IdObject> result = new LinkedHashSet<>();
        for (IdObject b : endpoints) {
            List<IdObject> path = new ArrayList<>();
            for (IdObject p = b; p != null && !result.contains(p); p = p.getParent()) {
                if (path.contains(p)) throw new IllegalArgumentException("Parent cycle at " + p.getName());
                if (p.getPivotPoint() == null) throw new IllegalArgumentException("Missing pivot on " + p.getName());
                path.add(p);
            }
            Collections.reverse(path);
            result.addAll(path);
        }
        return List.copyOf(result);
    }

    private static V pivot(IdObject b) { return new V(b.getPivotPoint()); }

    private static Q facing(Map<Bone, Bone> pairs) {
        Map<String, Bone> roles = new HashMap<>();
        for (Bone b : pairs.keySet()) roles.put(RigMatcher.role(b), b);
        for (String limb : List.of("arm", "thigh", "shoulder", "hand")) {
            Bone l = roles.get("l." + limb), r = roles.get("r." + limb);
            if (l == null || r == null) continue;
            V s = pivot(l).sub(pivot(r)), t = pivot(pairs.get(l)).sub(pivot(pairs.get(r)));
            if (Math.hypot(s.x,s.y) < EPS || Math.hypot(t.x,t.y) < EPS) continue;
            double angle = (Math.atan2(t.y,t.x) - Math.atan2(s.y,s.x)) / 2;
            return new Q(0, 0, Math.sin(angle), Math.cos(angle));
        }
        return Q.I;
    }

    private static Q restOffset(Bone s, Map<Bone, Bone> pairs, Q facing) {
        String role = RigMatcher.role(s);
        String next = switch (role.substring(role.indexOf('.') + 1)) {
            case "arm" -> "forearm";
            case "forearm" -> "hand";
            case "thigh" -> "shin";
            case "shin" -> "foot";
            case "foot" -> "toe";
            default -> "";
        };
        if (next.isEmpty()) return Q.I;
        String suffix = role.contains(".") ? role.substring(0, 2) + next : next;
        for (Bone end : pairs.keySet()) {
            if (RigMatcher.role(end).equals(suffix) && RigMatcher.ancestor(s, end)
                    && RigMatcher.ancestor(pairs.get(s), pairs.get(end))) {
                V donor = pivot(end).sub(pivot(s));
                V target = pivot(pairs.get(end)).sub(pivot(pairs.get(s)));
                return Q.between(target, facing.rotate(donor));
            }
        }
        return Q.I;
    }

    private static final class Samples {
        final AnimFlag rotations = track("Rotation"), translations = track("Translation"), scales = track("Scaling");
        boolean rotated, translated, scaled;
        Q last = Q.I;
        static AnimFlag track(String name) { return AnimFlag.createEmpty2018(name, InterpolationType.LINEAR, null); }
        void add(int t, Pose p) {
            QuaternionRotation r = p.rotation.rotation(last);
            last = new Q(r);
            rotations.addEntry(t, r);
            translations.addEntry(t, p.displacement.vertex());
            scales.addEntry(t, p.scale.vertex());
            rotated |= Math.abs(p.rotation.w) < 1 - 1e-12;
            translated |= p.displacement.length() > EPS;
            scaled |= p.scale.sub(V.ONE).length() > EPS;
        }
    }

    static void bake(HumanoidTransfer edit, Animation clip, Map<Bone,Bone> pairs, boolean align,
            boolean resize) {
        List<IdObject> source = hierarchy(pairs.keySet()), target = hierarchy(pairs.values());
        // RMS drops the parent scale at a flagged joint, but its position still follows the parent.
        Set<IdObject> independentScale = new HashSet<>();
        for (List<IdObject> rig : List.of(source, target)) {
            for (IdObject node : rig) {
                if (node.hasFlag(IdObject.NodeFlags.DONTINHERIT_SCALING)) independentScale.add(node);
                if (node.hasFlag(IdObject.NodeFlags.DONTINHERIT_ROTATION)
                        || node.hasFlag(IdObject.NodeFlags.DONTINHERIT_TRANSLATION))
                    edit.warn("Check joints with custom rotation or translation inheritance.");
            }
        }
        double scale = resize ? RigMatcher.scale(pairs) : 1;
        edit.scale = scale;
        Q facing = align ? facing(pairs) : Q.I;
        Map<IdObject, Bone> reverse = new LinkedHashMap<>();
        Map<Bone, Q> offsets = new HashMap<>();
        Map<Bone, Samples> data = new LinkedHashMap<>();
        pairs.forEach((s,t) -> {
            reverse.put(t, s);
            offsets.put(s, align ? restOffset(s, pairs, facing) : Q.I);
            data.put(t, new Samples());
        });
        SortedSet<Integer> times = new TreeSet<>();
        Map<IdObject, Map<String, Channel>> tracks = new HashMap<>();
        for (IdObject b : source) {
            Map<String, Channel> channels = new HashMap<>();
            tracks.put(b, channels);
            for (AnimFlag f : b.getAnimFlags()) {
                if (!Set.of("Scaling", "Rotation", "Translation").contains(f.getName())) continue;
                if (f.hasGlobalSeq()) {
                    edit.warn("Skipped donor global channels.");
                    continue;
                }
                Channel channel = new Channel(f, clip, times);
                if (channel.clip.size() > 0) channels.put(f.getName(), channel);
            }
            if (!channels.isEmpty() && !pairs.containsKey(b)) edit.folded++;
        }
        if (times.isEmpty()) { edit.warn("No local keys on matched bones or their parents."); return; }
        // Keep original key times and sample between them so mixed interpolation modes and
        // moving intermediate helpers survive the conversion. Bound pathological clip lengths.
        int stride = Math.max(33, (int) Math.ceil(clip.length() / 3600.0));
        for (long t = clip.getStart(); t < clip.getEnd(); t += stride) times.add((int)t);
        times.add(clip.getEnd());
        if ((long) times.size() * pairs.size() > 1_000_000)
            throw new IllegalArgumentException("Too many samples for a live preview. Shorten this sequence first.");
        for (int time : times) {
            Clock c = new Clock(clip, time);
            Map<IdObject, Pose> world = new HashMap<>();
            for (IdObject b : source) {
                Pose p = world.getOrDefault(b.getParent(), Pose.ID);
                Map<String, Channel> channels = tracks.get(b);
                Channel r = channels.get("Rotation"), d = channels.get("Translation"), s = channels.get("Scaling");
                Q q = r == null ? Q.I : new Q((QuaternionRotation)r.at(c));
                V delta = d == null ? V.ZERO : new V((Vertex)d.at(c));
                V size = s == null ? V.ONE : new V((Vertex)s.at(c));
                V displacement = p.displacement.add(p.rotation.rotate(p.scale.mul(delta)));
                // A skipped helper rotating around a different pivot also moves its child.
                if (b.getParent() != null && !pairs.containsKey(b.getParent())) {
                    IdObject anchor = b.getParent().getParent();
                    while (anchor != null && !pairs.containsKey(anchor)) anchor = anchor.getParent();
                    Pose base = world.getOrDefault(anchor, Pose.ID);
                    V link = pivot(b).sub(pivot(b.getParent()));
                    displacement = displacement.add(p.rotation.rotate(p.scale.mul(link)))
                            .sub(base.rotation.rotate(base.scale.mul(link)));
                }
                world.put(b, new Pose(p.rotation.mul(q), displacement,
                        independentScale.contains(b) ? size : p.scale.mul(size)));
            }
            Map<IdObject, Pose> solved = new HashMap<>();
            int out = edit.animation().getStart() + (time - clip.getStart());
            for (IdObject b : target) {
                Pose parent = solved.getOrDefault(b.getParent(), Pose.ID);
                Bone donor = reverse.get(b);
                if (donor == null) {
                    solved.put(b, independentScale.contains(b)
                            ? new Pose(parent.rotation, parent.displacement, V.ONE) : parent);
                    continue;
                }
                Pose desired = world.get(donor);
                Pose pose = new Pose(facing.mul(desired.rotation).mul(facing.inverse()).mul(offsets.get(donor)),
                        facing.rotate(desired.displacement).times(scale), desired.scale);
                data.get(b).add(out, pose.relativeTo(parent, !independentScale.contains(b)));
                solved.put(b, pose);
            }
        }
        data.forEach((bone, keys) -> {
            if (keys.rotated) edit.motion(bone, keys.rotations);
            if (keys.translated) edit.motion(bone, keys.translations);
            if (keys.scaled) edit.motion(bone, keys.scales);
        });
    }
}
