package com.hiveworkshop.wc3.animation;

import java.nio.file.Files;
import java.util.Map;
import java.util.List;
import com.hiveworkshop.wc3.gui.modeledit.actions.newsys.ModelStructureChangeListener;
import com.hiveworkshop.wc3.mdl.*;
import com.hiveworkshop.wc3.mdl.v2.timelines.InterpolationType;
import static com.hiveworkshop.wc3.mdl.v2.timelines.InterpolationType.*;

/** Exercise the actual RMS model, interpolation and serialization classes in the shipped JAR. */
public final class TransferChecks {
    static int passed;
    static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
        passed++;
    }
    static void near(double expected, double actual) {
        check(Math.abs(expected-actual) < 0.0001, "Expected " + expected + ", got " + actual);
    }
    static void reject(Runnable operation, String reason) {
        try { operation.run(); }
        catch (IllegalArgumentException error) {
            check(error.getMessage().contains(reason), error.toString());
            return;
        }
        throw new AssertionError("Expected rejection " + reason);
    }
    static Bone joint(EditableModel model, String name, IdObject parent, double x, double y, double z) {
        Bone b = new Bone(name);
        b.setPivotPoint(new Vertex(x,y,z));
        b.setParent(parent);
        model.add(b);
        return b;
    }
    static AnimFlag track(TimelineContainer b, String name, InterpolationType mode) {
        AnimFlag f = AnimFlag.createEmpty2018(name, mode, null);
        b.add(f);
        return f;
    }
    static Geoset triangle(EditableModel m, Bone b, String texture) {
        Geoset g = new Geoset();
        m.add(g);
        Bitmap bitmap = new Bitmap(texture);
        Material material = new Material(new Layer("Blend", bitmap));
        m.add(bitmap);
        m.add(material);
        g.setMaterial(material);
        for (int i = 0; i < 3; i++) {
            GeosetVertex v = new GeosetVertex(0, i == 1 ? 1 : 0, i == 2 ? 1 : 0, new Normal(1,0,0));
            v.setGeoset(g);
            v.addBoneAttachment((short)255, b);
            v.addTVertex(new TVertex(0,0));
            g.add(v);
        }
        g.add(new Triangle(g.getVertex(0),g.getVertex(1),g.getVertex(2),g));
        g.setExtents(g.calculateExtent());
        for (Animation anim : m.getAnims()) g.add(new Animation(g.getExtents()));
        return g;
    }
    static class Fixture {
        EditableModel donor = new EditableModel("source"), target = new EditableModel("receiver");
        Animation clip = new Animation("Walk", 1000, 1200), stand = new Animation("Stand", 0, 400);
        Bone hips = joint(donor, "mixamorig:Hips", null, 0,0,0);
        Bone chest = joint(donor, "Bip01 Spine2", hips, 0,0,5);
        Bone pelvis = joint(target, "Bone_Pelvis", null, 0,0,0);
        Bone torso = joint(target, "Chest", pelvis, 0,0,10);
        AnimFlag travel = track(hips, "Translation", LINEAR);
        Fixture() {
            target.setExtents(new ExtLog(new Vertex(-1,-1,-1),new Vertex(1,1,10),11));
            donor.add(clip);
            target.add(stand);
            travel.addEntry(50, new Vertex(500,0,0));
            travel.addEntry(1000, new Vertex(0,0,0));
            travel.addEntry(1200, new Vertex(4,0,0));
            travel.addEntry(2000, new Vertex(-500,0,0));
        }
        HumanoidTransfer transfer(Map<Bone,Bone> map) {
            return new HumanoidTransfer(donor,target,clip,map,null,true,true,ModelStructureChangeListener.DO_NOTHING);
        }
        HumanoidTransfer transfer() { return transfer(Map.of(hips,pelvis,chest,torso)); }
    }

    static void matching() {
        Fixture f = new Fixture();
        Bone l = joint(f.donor, "mixamorig:LeftArm", f.chest,0,2,4);
        Bone r = joint(f.donor, "Bip01 R Forearm", f.chest,0,-2,5);
        Bone lt = joint(f.target, "upper_arm.L", f.torso,0,4,8);
        Bone rt = joint(f.target, "Elbow_Right", f.torso,0,-4,10);
        var map = RigMatcher.match(f.donor, f.target);
        check(map.get(f.hips).target()==f.pelvis && map.get(f.chest).target()==f.torso, "core aliases");
        check(map.get(l).target()==lt && map.get(r).target()==rt, "side aliases");
        Bone d = joint(f.donor, "Bone011", f.hips, 0,1,1);
        Bone t = joint(f.target, "Box87", f.pelvis, 0,2,2);
        check(RigMatcher.match(f.donor,f.target).get(d).target()==t, "geometry fallback");
        joint(f.target, "Box88", f.pelvis,0,2,2);
        check(!RigMatcher.match(f.donor,f.target).containsKey(d), "reject ambiguous pivot");
        reject(() -> f.transfer(Map.of(l,lt,r,lt)), "only one");
        f.hips.setParent(f.chest);
        reject(f::transfer, "cycle");
        check(f.target.getAnimsSize()==1,"failed mapping did not edit receiver");
    }

    static void interpolationAndUndo() {
        for (InterpolationType mode : List.of(BEZIER, HERMITE, LINEAR, DONT_INTERP)) {
            Fixture f = new Fixture();
            AnimFlag existing = track(f.pelvis,"Translation",mode);
            Vertex saved = new Vertex(2,0,0);
            HumanoidTransfer.sample(existing, 0, saved);
            HumanoidTransfer.sample(existing, 550, saved);
            f.clip.setNonLooping(true);
            f.clip.setName("Stand");
            HumanoidTransfer edit = f.transfer();
            check(existing.size()==2 && f.target.getAnimsSize()==1, "read-only plan");
            edit.preview();
            check(edit.animation().getStart()==850 && edit.animation().length()==200, "time range after loose keys");
            check(edit.animation().getName().equals("Stand 2") && edit.animation().isNonLooping(), "tags and name");
            check(existing.getInterpTypeAsEnum()==mode && existing.getValues().get(0)==saved,"preserve old mode and keys");
            near(8, ((Vertex)existing.valueAt(1050)).x);
            near(8*33.0/200, ((Vertex)existing.valueAt(883)).x);
            if (existing.tans()) check(existing.getInTans().size()==existing.size() && existing.getOutTans().size()==existing.size(),"tangent count");
            edit.cancelPreview();
            check(existing.size()==2 && f.target.getAnimsSize()==1, "discard");
            edit.redo();
            ((Vertex)existing.valueAt(1050)).x = 7;
            near(4, ((Vertex)f.travel.valueAt(1200)).x);
            edit.undo();
            check(existing.size()==2 && f.target.getAnims().equals(List.of(f.stand)), "undo");
            edit.redo();
            check(f.target.getAnimsSize()==2, "redo");
        }
    }

    static void helpersAndRestPose() {
        Fixture f = new Fixture();
        Helper pivot = new Helper("helper01");
        pivot.setParent(f.hips);
        pivot.setPivotPoint(new Vertex(0,0,0));
        f.donor.add(pivot);
        f.chest.setParent(pivot);
        AnimFlag rot = track(pivot,"Rotation",LINEAR);
        rot.addEntry(1000, new QuaternionRotation(0,0,0,1));
        double s = Math.sqrt(0.5);
        rot.addEntry(1200,new QuaternionRotation(0,s,0,s));
        HumanoidTransfer edit = f.transfer();
        edit.redo();
        int end = edit.animation().getEnd();
        check(edit.folded==1,"folded helper");
        QuaternionRotation q = (QuaternionRotation)AnimFlag.find(f.torso.getAnimFlags(),"Rotation").valueAt(end);
        near(s,q.b);
        Vertex offset = (Vertex)AnimFlag.find(f.torso.getAnimFlags(),"Translation").valueAt(end);
        near(10,offset.x);
        near(-10,offset.z);
        edit.undo();
        check(f.torso.getAnimFlags().isEmpty(), "new tracks undone");
        Fixture g = new Fixture();
        Bone arm = joint(g.donor,"LeftArm",g.chest,0,1,5);
        Bone fore = joint(g.donor,"LeftForeArm",arm,0,2,5);
        Bone receiver = joint(g.target,"UpperArm.L",g.torso,0,2,10);
        Bone lower = joint(g.target,"Forearm.L",receiver,0,2,8);
        var adjusted = g.transfer(Map.of(g.hips,g.pelvis,g.chest,g.torso,arm,receiver,fore,lower));
        adjusted.redo();
        var align = (QuaternionRotation)AnimFlag.find(receiver.getAnimFlags(),"Rotation").getValues().get(0);
        near(s,align.a);
        near(s,align.d);
    }

    static void visibility() {
        Fixture f = new Fixture();
        f.clip.setName("Death");
        Animation death = new Animation("Death",600,1000);
        f.target.add(death);
        Geoset body = triangle(f.target,f.pelvis,"Body.blp");
        GeosetAnim ga = new GeosetAnim(body);
        f.target.add(ga);
        body.setGeosetAnim(ga);
        AnimFlag alpha = track(ga, "Alpha", DONT_INTERP);
        alpha.addEntry(0,1.0);
        alpha.addEntry(600,1.0);
        alpha.addEntry(800,0.0);
        AnimFlag layer = track(body.getMaterial().firstLayer(),"Alpha",BEZIER);
        layer.addEntry(600,0.25,0.1,0.2);
        Attachment a = new Attachment("Hat");
        a.setPivotPoint(new Vertex(0,0,0));
        f.target.add(a);
        AnimFlag attach = track(a, "Visibility", DONT_INTERP);
        attach.addEntry(600,0.0);
        AnimFlag global = track(f.torso,"Scaling",LINEAR);
        global.setGlobSeq(900);
        global.addEntry(0, new Vertex(1,1,1));
        track(f.chest,"Scaling",LINEAR).addEntry(1100,new Vertex(2,2,2));
        HumanoidTransfer e = f.transfer();
        e.redo();
        int start = e.animation().getStart();
        near(1, (Double)alpha.valueAt(start));
        near(0, (Double)alpha.valueAt(start+100));
        near(0.2, (Double)layer.outTanAt(start));
        near(0, (Double)attach.valueAt(start));
        check(global.size()==1 && f.torso.getAnimFlags().size()==1,"protected global scale");
        check(body.getAnims().size()==3,"geoset extents");
        e.undo();
        check(alpha.size()==3 && layer.size()==1 && attach.size()==1 && body.getAnims().size()==2, "visibility undo");
        f.clip.setName("Decay Bone");
        Geoset corpse = triangle(f.target,f.pelvis,"Textures\\Gutz.blp");
        var decay = f.transfer();
        decay.redo();
        int t = decay.animation().getStart();
        near(1,(Double)corpse.getVisibilityFlag().valueAt(t));
        near(0,(Double)corpse.getVisibilityFlag().valueAt(t+200));
        near(0,(Double)alpha.valueAt(t));
        decay.undo();
        check(corpse.getGeosetAnim()==null && f.target.getGeosetAnims().size()==1, "synthetic tracks undone");
    }

    static void scaleInheritance() {
        for (boolean donor : List.of(false, true)) {
            Fixture f = new Fixture();
            (donor ? f.chest : f.torso).add(IdObject.NodeFlags.DONTINHERIT_SCALING.getMdlText());
            track(f.hips, "Scaling", LINEAR).addEntry(1000, new Vertex(2,2,2));
            var transfer = f.transfer();
            transfer.redo();
            AnimFlag child = AnimFlag.find(f.torso.getAnimFlags(), "Scaling");
            near(donor ? 0.5 : 2, ((Vertex)child.valueAt(transfer.animation().getStart())).x);
            transfer.undo();
            check(f.torso.getAnimFlags().isEmpty(), "receiver scale restored");
        }
    }

    static void disk() throws Exception {
        for (String extension : List.of(".mdx", ".mdl")) {
            Fixture f = new Fixture();
            Geoset g = triangle(f.target,f.pelvis,"Test.blp");
            GeosetAnim ga = new GeosetAnim(g);
            g.setGeosetAnim(ga);
            f.target.add(ga);
            track(ga,"Alpha",LINEAR).addEntry(0,0.75);
            HumanoidTransfer edit = f.transfer();
            edit.redo();
            var path = Files.createTempFile("rms-transfer",extension);
            try {
                f.target.printTo(path.toFile(),false);
                var read = EditableModel.read(path.toFile());
                check(read.getAnimsSize()==2 && read.getAnim(1).getName().equals("Walk"),extension+" sequence");
                check(read.getGeosetsSize()==1,extension+" mesh");
                near(0.75, (Double)read.getGeoset(0).getVisibilityFlag().valueAt(edit.animation().getStart()));
                Bone b = RigMatcher.bones(read).stream().filter(x->x.getName().equals("Bone_Pelvis")).findFirst().orElseThrow();
                near(8, ((Vertex)AnimFlag.find(b.getAnimFlags(),"Translation").valueAt(edit.animation().getEnd())).x);
            } finally { Files.deleteIfExists(path); }
        }
    }
    public static void main(String[] args) throws Exception {
        matching();
        interpolationAndUndo();
        helpersAndRestPose();
        visibility();
        scaleInheritance();
        disk();
        System.out.println("PASS " + passed + " humanoid animation transfer checks");
    }
}
