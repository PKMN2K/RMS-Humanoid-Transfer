package com.hiveworkshop.wc3.animation;

import java.util.*;
import java.util.function.Function;

import com.hiveworkshop.wc3.mdl.Bone;
import com.hiveworkshop.wc3.mdl.EditableModel;
import com.hiveworkshop.wc3.mdl.IdObject;
import com.hiveworkshop.wc3.mdl.Vertex;

/** One-to-one donor -> receiver mapping. Helpers are Bone subclasses in RMS. */
public final class RigMatcher {
    private RigMatcher() {}

    public record Match(Bone target, String reason) {}

    public static List<Bone> bones(EditableModel model) {
        return model.getIdObjects().stream().filter(Bone.class::isInstance).map(Bone.class::cast).toList();
    }

    private static String name(Bone b) {
        return Objects.toString(b.getName(), "").toLowerCase(Locale.ROOT)
                .replaceFirst("^.*:", "").replaceAll("[^a-z0-9]", "")
                .replaceFirst("^(?:mixamorig[0-9]*|bip[0-9]*|armature|helper|bone|jnt|def)+(?=[a-z])", "")
                .replaceFirst("(?:bone|jnt)$", "");
    }

    private static String part(String n) {
        return switch (n) {
            case "root", "master", "origin", "global", "armature", "base" -> "root";
            case "hips", "pelvis", "hip", "waist", "cog", "center", "body" -> "hips";
            case "spine", "spine0", "spine00", "lowerback", "abdomen" -> "spine";
            case "spine1", "spine01", "middleback" -> "spine1";
            case "spine2", "spine02", "chest", "thorax", "torso", "upperback" -> "chest";
            case "spine3", "spine03", "upperchest" -> "upperchest";
            case "neck", "neck1", "neck01" -> "neck";
            case "head", "head1", "skull" -> "head";
            case "clavicle", "clavical", "collar", "shoulder", "collarbone" -> "shoulder";
            case "arm", "upperarm", "uparm", "armupper", "bicep", "biceps", "humerus" -> "arm";
            case "forearm", "elbow", "lowerarm", "armlower", "loarm", "ulna" -> "forearm";
            case "hand", "wrist", "palm", "fist" -> "hand";
            case "upleg", "upperleg", "legupper", "thigh", "femur" -> "thigh";
            case "knee", "shin", "leg", "calf", "lowerleg", "leglower" -> "shin";
            case "foot", "ankle" -> "foot";
            case "toes", "toe", "toe0", "toebase", "ball" -> "toe";
            default -> "";
        };
    }

    static String role(Bone b) {
        String n = name(b);
        for (String side : List.of("left", "right", "l", "r")) {
            String core = n.startsWith(side) ? n.substring(side.length())
                    : n.endsWith(side) ? n.substring(0, n.length() - side.length()) : "";
            String p = part(core.replaceFirst("0?1$", ""));
            if (!p.isEmpty()) return side.charAt(0) + "." + p;
        }
        return part(n);
    }

    public static Map<Bone, Match> match(EditableModel source, EditableModel target) {
        List<Bone> donors = bones(source), targets = bones(target);
        Map<Bone, Match> result = new LinkedHashMap<>();
        Set<Bone> used = new HashSet<>();
        pairUnique(donors, targets, result, used, RigMatcher::name, "Name");
        pairUnique(donors, targets, result, used, RigMatcher::role, "Anatomy");
        // Pivot matching is deliberately conservative. Reject ambiguous nearest neighbours
        // and incompatible known roles. Do not guess the side of a named paired limb.
        Frame from = new Frame(donors), to = new Frame(targets);
        if (from.height > 0 && to.height > 0) {
            for (Bone d : donors) {
                if (result.containsKey(d) || d.getPivotPoint() == null) continue;
                Bone best = null;
                double first = 0.145, second = Double.POSITIVE_INFINITY;
                for (Bone t : targets) {
                    if (used.contains(t) || t.getPivotPoint() == null) continue;
                    String dr = role(d), tr = role(t);
                    if (!dr.isEmpty() && !tr.isEmpty() && !dr.equals(tr)) continue;
                    double score = from.point(d).distance(to.point(t));
                    if (d.getParent() instanceof Bone parent && result.containsKey(parent)
                            && !ancestor(result.get(parent).target(), t)) score += 0.12;
                    if (score < first) {
                        second = first;
                        first = score;
                        best = t;
                    } else if (score < second) second = score;
                }
                if (best != null && second - first > 0.025) {
                    result.put(d, new Match(best, "Pivot • check"));
                    used.add(best);
                }
            }
        }
        return result;
    }

    private static void pairUnique(List<Bone> donors, List<Bone> targets, Map<Bone, Match> result,
            Set<Bone> used, Function<Bone, String> key, String reason) {
        Map<String, List<Bone>> left = groups(donors, key), right = groups(targets, key);
        left.forEach((k, group) -> {
            List<Bone> options = right.getOrDefault(k, List.of());
            if (group.size() == 1 && options.size() == 1 && !result.containsKey(group.get(0))
                    && used.add(options.get(0))) result.put(group.get(0), new Match(options.get(0), reason));
        });
    }

    private static Map<String, List<Bone>> groups(List<Bone> nodes, Function<Bone, String> key) {
        Map<String, List<Bone>> result = new LinkedHashMap<>();
        for (Bone b : nodes) {
            String k = key.apply(b);
            if (!k.isEmpty() && !k.matches("(?:bone|helper|object|box|mesh)?[0-9]+"))
                result.computeIfAbsent(k, ignored -> new ArrayList<>()).add(b);
        }
        return result;
    }

    static boolean ancestor(Bone parent, Bone child) {
        Set<IdObject> seen = new HashSet<>();
        for (IdObject p = child.getParent(); p != null && seen.add(p); p = p.getParent())
            if (p == parent) return true;
        return false;
    }

    private static final class Frame {
        double height;
        Vertex center;
        Frame(List<Bone> bones) {
            double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
            double x = 0, y = 0;
            int count = 0;
            for (Bone b : bones) {
                Vertex p = b.getPivotPoint();
                if (p == null) continue;
                min = Math.min(min, p.z);
                max = Math.max(max, p.z);
                x += p.x;
                y += p.y;
                count++;
            }
            height = max - min;
            if (count > 0) center = new Vertex(x / count, y / count, min);
        }
        Vertex point(Bone b) {
            Vertex p = b.getPivotPoint();
            return new Vertex((p.x - center.x) / height, (p.y - center.y) / height, (p.z - center.z) / height);
        }
    }

    static double scale(Map<Bone, Bone> pairs) {
        List<Double> ratios = new ArrayList<>();
        for (Bone b : pairs.keySet()) {
            for (IdObject p = b.getParent(); p != null; p = p.getParent()) {
                if (!pairs.containsKey(p)) continue;
                double s = b.getPivotPoint().distance(p.getPivotPoint());
                double t = pairs.get(b).getPivotPoint().distance(pairs.get(p).getPivotPoint());
                if (s > 1e-6 && t > 1e-6) ratios.add(t / s);
                break;
            }
        }
        if (ratios.isEmpty()) return 1;
        Collections.sort(ratios);
        int mid = ratios.size() / 2;
        return (ratios.get(mid) + ratios.get((ratios.size() - 1) / 2)) / 2;
    }
}
