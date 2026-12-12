package com.hiveworkshop.wc3.animation;

import java.util.*;
import com.hiveworkshop.wc3.mdl.*;
import com.hiveworkshop.wc3.mdl.v2.timelines.InterpolationType;

/** Use the target's own geosets, materials and effects. Donor geoset indices have no meaning here. */
final class Visibility {
    private static String name(Animation a) {
        return a.getName().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
    }

    private static String family(Animation a) {
        String n = name(a);
        if (n.contains("decay")) return n.contains("bone") ? "decay bone" : "decay flesh";
        if (n.contains("death")) return "death";
        if (n.contains("dissipate")) return "dissipate";
        return n.split(" ")[0];
    }

    static Animation choose(EditableModel model, Animation donor) {
        String key = name(donor);
        Animation best = null;
        int high = 0;
        for (Animation a : model.getAnims()) {
            if (a.length() <= 0) continue;
            String n = name(a);
            if (n.equals(key)) return a;
            boolean form = n.contains("alternate") == key.contains("alternate");
            int score = family(a).equals(family(donor)) ? (form ? 90 : 50)
                    : n.startsWith("stand") ? (form ? 70 : 30)
                    : n.startsWith("walk") || n.startsWith("attack") ? (form ? 40 : 20) : 0;
            if (score > high) { best = a; high = score; }
        }
        return best;
    }

    private static boolean corpse(Geoset g) {
        if (g.getMaterial() == null) return false;
        for (Layer l : g.getMaterial().getLayers()) {
            Bitmap b = l.firstTexture();
            if (b == null || b.getPath() == null) continue;
            String path = b.getPath().replace('\\','/').toLowerCase(Locale.ROOT);
            String file = path.substring(path.lastIndexOf('/') + 1);
            if (file.matches("(?:gutz|guts|corpse)(?:[0-9_].*)?\\.(?:blp|dds|tga)")) return true;
        }
        return false;
    }

    static void apply(HumanoidTransfer edit, Animation donor, Animation reference, boolean forced) {
        EditableModel model = edit.target;
        boolean same = reference != null && family(donor).equals(family(reference));
        String type = family(donor);
        boolean bone = type.equals("decay bone");
        boolean fallback = !forced && !same;
        boolean hasCorpse = model.getGeosets().stream().anyMatch(Visibility::corpse);
        if (fallback) edit.warn("No matching visibility sequence. Check the preview.");
        if (fallback && bone && !hasCorpse) edit.warn("No recognizable corpse mesh. Fading the body instead.");
        Set<AnimFlag> handled = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Geoset g : model.getGeosets()) {
            GeosetAnim ga = g.getGeosetAnim();
            boolean remains = corpse(g);
            boolean generate = fallback && (remains || bone || type.equals("dissipate"));
            AnimFlag alpha = null;
            if (ga != null) {
                for (AnimFlag f : ga.getAnimFlags()) {
                    if (visible(f)) { alpha = f; break; }
                }
            }
            if (generate) {
                if (alpha != null) {
                    handled.add(alpha);
                    if (alpha.hasGlobalSeq()) { edit.warn("Kept global visibility."); continue; }
                }
                double initial = remains ? (bone ? 1 : 0) : hasCorpse && bone ? 0
                        : valueAtStart(ga, alpha, reference);
                boolean fade = bone && (remains || !hasCorpse) || type.equals("dissipate") && !remains;
                if (alpha == null && !fade && initial == staticAlpha(ga)) continue;
                AnimFlag delta = alpha == null ? AnimFlag.createEmpty2018("Alpha", InterpolationType.LINEAR, null)
                        : AnimFlag.buildEmptyFrom(alpha);
                if (alpha == null) {
                    // New animated alpha supersedes static alpha, so preserve every existing sequence.
                    for (Animation old : model.getAnims())
                        delta.addEntry(old.getStart(), staticAlpha(ga));
                    delta.sort();
                }
                int end = edit.animation().getEnd();
                HumanoidTransfer.sample(delta, edit.animation().getStart(), initial);
                int fadeStart = end - edit.animation().length() / 4;
                if (fade && fadeStart < end) HumanoidTransfer.sample(delta, fadeStart, initial);
                HumanoidTransfer.sample(delta, end, fade ? 0.0 : initial);
                if (alpha == null) {
                    GeosetAnim owner = ga == null ? new GeosetAnim(g) : ga;
                    if (ga == null) edit.stage(() -> { model.add(owner); g.setGeosetAnim(owner); },
                            () -> { g.setGeosetAnim(null); model.remove(owner); });
                    edit.install(owner, delta);
                } else edit.append(alpha, delta);
                edit.visibility++;
            }
        }
        for (AnimFlag f : model.getAllAnimFlags()) {
            if (!visible(f) || !handled.add(f)) continue;
            if (f.hasGlobalSeq()) { edit.warn("Kept global visibility."); continue; }
            AnimFlag delta = AnimFlag.buildEmptyFrom(f);
            if (reference != null && reference.length() > 0) {
                // Multiple keys may round to the same timestamp on a shorter clip. Keep the last.
                Map<Integer,AnimFlag.Entry> keys = new TreeMap<>();
                for (int i = 0; i < f.size(); i++) {
                    int t = f.getTimes().get(i);
                    if (t < reference.getStart() || t > reference.getEnd()) continue;
                    int offset = (int)Math.round((t - reference.getStart()) * (double)edit.animation().length()
                            / reference.length());
                    keys.put(edit.animation().getStart() + offset, f.getEntry(i));
                }
                keys.forEach((time,e) -> {
                    if (f.tans()) delta.addEntry(time, e.value, e.inTan, e.outTan);
                    else delta.addEntry(time, e.value);
                });
            }
            if (delta.size() == 0) {
                // A missing sequence defaults to visible on meshes and off for unsupported effects.
                double v = reference == null && f.getName().equals("Visibility") ? 0 : 1;
                HumanoidTransfer.sample(delta, edit.animation().getStart(), v);
            }
            edit.append(f, delta);
            edit.visibility++;
        }
    }

    private static boolean visible(AnimFlag f) {
        return f.getName().equals("Visibility") || f.getName().equals("Alpha");
    }

    private static double staticAlpha(GeosetAnim ga) {
        return ga == null || ga.getStaticAlpha() < 0 ? 1 : ga.getStaticAlpha();
    }

    private static double valueAtStart(GeosetAnim ga, AnimFlag alpha, Animation a) {
        if (a != null && alpha != null) {
            for (int i = 0; i < alpha.size(); i++) {
                int t = alpha.getTimes().get(i);
                if (t >= a.getStart() && t <= a.getEnd()) return ((Number)alpha.getValues().get(i)).doubleValue();
            }
        }
        return staticAlpha(ga);
    }
}
