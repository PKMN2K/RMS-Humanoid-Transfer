package com.hiveworkshop.wc3.gui.modeledit.cutpaste;

import java.nio.file.Files;
import java.util.List;

import com.hiveworkshop.wc3.animation.DeathDecayRepair;
import com.hiveworkshop.wc3.gui.modelviewer.AnimatedRenderEnvironment;
import com.hiveworkshop.wc3.mdl.*;
import com.hiveworkshop.wc3.mdl.v2.timelines.InterpolationType;
import static com.hiveworkshop.wc3.mdl.v2.timelines.InterpolationType.*;

public final class DriverChecks {
    static int checks;

    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
    }

    static void near(double actual, double expected) {
        check(Math.abs(actual - expected) < 0.0001, "Expected " + expected + ", got " + actual);
    }

    record Time(Animation clip, int offset) implements AnimatedRenderEnvironment {
        public int getAnimationTime() { return offset; }
        public Animation getCurrentAnimation() { return clip; }
        public int getGlobalSeqTime(int length) { return 0; }
    }

    static double visibility(Geoset g, Animation a, int offset) {
        Time time = new Time(a, offset);
        return (g.getGeosetAnim() == null ? 1 : g.getGeosetAnim().getRenderVisibility(time))
                * g.getMaterial().firstLayer().getRenderVisibility(time);
    }

    static Geoset part(EditableModel model, String texture, Bone bone) {
        Geoset g = new Geoset();
        model.add(g);
        g.setMaterial(new Material(new Layer("Blend", new Bitmap(texture))));
        model.add(g.getMaterial());
        for (int i = 0; i < 3; i++) {
            GeosetVertex v = new GeosetVertex(0,i == 1 ? 1 : 0,i == 2 ? 1 : 0,new Normal(1,0,0));
            v.setGeoset(g);
            v.addBoneAttachment((short)255, bone);
            v.addTVertex(new TVertex(0,0));
            g.add(v);
        }
        g.add(new Triangle(g.getVertex(0),g.getVertex(1),g.getVertex(2),g));
        g.setExtents(g.calculateExtent());
        for (Animation a : model.getAnims()) g.add(new Animation(g.getExtents()));
        return g;
    }

    static AnimFlag alpha(Geoset g, InterpolationType mode) {
        AnimFlag f = AnimFlag.createEmpty2018("Alpha",mode,null);
        g.forceGetGeosetAnim().add(f);
        return f;
    }

    static class Vehicle {
        final EditableModel model = new EditableModel("Vehicle");
        final Bone body = new Bone("Body"), seat = new Bone("Driver");
        final Animation stand = new Animation("Stand", 0, 500);
        final Animation death = new Animation("Death", 1000, 2000);
        final Animation flesh = new Animation("Decay Flesh", 2300, 3000);
        final Animation bone = new Animation("Decay Bone", 3300, 4000);
        final Animation alt = new Animation("Death Alternate", 4300, 5000);
        final Animation walk = new Animation("Walk", 5300, 6000);
        final Geoset hull, torso, head;
        int refreshes;
        Vehicle() {
            model.setExtents(new ExtLog(new Vertex(0,0,0),new Vertex(1,1,1),2));
            for (Animation clip : List.of(stand,death,flesh,bone,alt,walk)) model.add(clip);
            model.add(body);
            seat.setParent(body);
            model.add(seat);
            hull = part(model,"Chassis.blp",body);
            Geoset old = part(model,"Original.blp",seat);
            alpha(old,LINEAR).addEntry(2000,0.0);
            model.remove(old.getGeosetAnim());
            model.remove(old);
            EditableModel clipboard = new EditableModel("Clipboard");
            torso = part(clipboard,"Driver.blp",seat);
            head = part(clipboard,"Driver.blp",seat);
            var handler = new ViewportTransferHandler();
            handler.setKeepGeosetsSeparate(true);
            handler.pasteGeosets(clipboard,model);
        }
        DeathDecayRepair edit(Geoset ref, boolean hide) {
            return new DeathDecayRepair(model,List.of(torso,head),ref,80,hide,()->refreshes++);
        }
    }

    static void vehicleAndDriver() {
        Vehicle v = new Vehicle();
        check(v.torso.getParentModel()==v.model && v.head.getParentModel()==v.model,"correct paste owner");
        check(v.model.getGeosetsSize()==3,"separate meshes");
        Geoset remains = part(v.model,"Textures\\Gutz.blp",v.body);
        AnimFlag corpse = alpha(remains,DONT_INTERP);
        corpse.addEntry(0,0.0);
        corpse.addEntry(1000,0.0);
        corpse.addEntry(3300,1.0);
        AnimFlag chassis = alpha(v.hull,LINEAR);
        chassis.addEntry(0,1.0);
        chassis.addEntry(1000,1.0);
        chassis.addEntry(1400,1.0);
        chassis.addEntry(1800,0.0);
        chassis.addEntry(2000,0.0);
        chassis.addEntry(2300,0.0);
        chassis.addEntry(3300,0.0);
        chassis.addEntry(4300,1.0);
        chassis.addEntry(5000,0.0);
        AnimFlag head = alpha(v.head,BEZIER);
        head.addEntry(0,0.25,0.15,0.35);
        head.addEntry(1500,1.0,1.0,1.0);
        head.addEntry(5300,0.6,0.8,0.7);
        Vertex color = new Vertex(0.1,0.2,0.3);
        GeosetAnim original = v.head.getGeosetAnim();
        original.setStaticColor(color);
        original.setDropShadow(true);
        Geoset choice = DeathDecayRepair.suggest(v.model,List.of(v.head,v.torso));
        check(choice==v.hull,"select live hull instead of remains");
        var edit = v.edit(choice,false);
        check(v.torso.getGeosetAnim()==null,"no change on construction");
        edit.preview();
        check(v.refreshes==0,"preview excluded from history");
        near(visibility(v.head,v.death,600),0.5);
        near(visibility(v.torso,v.death,600),0.5);
        near(visibility(v.head,v.stand,20),0.25);
        near(visibility(v.head,v.walk,50),0.6);
        near((Double)v.head.getVisibilityFlag().outTanAt(5300),0.7);
        near(visibility(v.torso,v.stand,10),1);
        for (Geoset g : List.of(v.torso,v.head)) {
            near(visibility(g,v.flesh,350),0);
            near(visibility(g,v.bone,600),0);
            near(visibility(g,v.alt,350),0.5);
            check(g.getVertex(0).getLinks().get(0).bone==v.seat && v.seat.getParent()==v.body,"rig unchanged");
        }
        check(original.getStaticColor()==color && original.isDropShadow(),"color and shadow preserved");
        check(v.torso.getVisibilityFlag()!=chassis && v.torso.getVisibilityFlag()!=v.head.getVisibilityFlag(),"independent alpha");
        edit.discard();
        check(v.torso.getGeosetAnim()==null && v.head.getVisibilityFlag()==head,"preview discarded");
        edit.redo();
        edit.undo();
        check(v.refreshes==2 && v.head.getVisibilityFlag()==head && v.torso.getGeosetAnim()==null,"undo");
        edit.redo();
        check(v.model.getGeosetAnims().size()==4 && chassis.size()==9,"redo without duplicates");
        near(visibility(v.torso,v.death,900),0);
        near(visibility(remains,v.bone,550),1);
    }

    static void layerAndFallback() {
        Vehicle v = new Vehicle();
        Layer layer = v.hull.getMaterial().firstLayer();
        AnimFlag f = AnimFlag.createEmpty2018("Alpha",LINEAR,null);
        layer.add(f);
        f.addEntry(1000,1.0);
        f.addEntry(2000,0.0);
        f.addEntry(2300,1.0);
        check(DeathDecayRepair.suggest(v.model,List.of(v.head,v.torso))==v.hull,"material-only reference");
        v.head.setMaterial(v.hull.getMaterial());
        var action = v.edit(v.hull, true);
        action.redo();
        near(visibility(v.torso,v.death,500),0.5);
        near(visibility(v.head,v.death,500),0.5);
        near(visibility(v.torso,v.flesh,70),0);
        near(visibility(v.hull,v.flesh,70),1);
        check(layer.getVisibilityFlag()==f && f.size()==3,"shared material unchanged");
        action.undo();
        action = v.edit(v.hull,false);
        action.redo();
        near(visibility(v.head,v.flesh,70),1);
        near(visibility(v.head,v.bone,70),0);
        action.undo();
        v = new Vehicle();
        check(DeathDecayRepair.suggest(v.model,List.of(v.head,v.torso))==null,"static model generates timing");
        v.torso.forceGetGeosetAnim().setStaticAlpha(0.75);
        action = v.edit(null,false);
        action.redo();
        near(visibility(v.torso,v.stand,70),0.75);
        near(visibility(v.torso,v.death,500),0.75);
        near(visibility(v.torso,v.death,999),0);
        near(visibility(v.head,v.bone,330),0);
        near(visibility(v.head,v.flesh,0),0);
        near(visibility(v.head,v.walk,1),1);
        near(visibility(v.hull,v.death,999),1);
        action.undo();
        near(v.torso.getGeosetAnim().getStaticAlpha(),0.75);
        check(v.head.getGeosetAnim()==null,"no residual geoset animation");
    }

    @SuppressWarnings("deprecation")
    static void olderPaste() {
        Vehicle v = new Vehicle();
        EditableModel clipboard = new EditableModel("Old clipboard");
        v.head.setParentModel(clipboard);
        GeosetAnim orphan = new GeosetAnim(v.head);
        orphan.setGeosetId(8);
        v.head.setGeosetAnim(orphan);
        AnimFlag f = alpha(v.hull,DONT_INTERP);
        f.addEntry(1000,1.0);
        f.addEntry(1600,0.0);
        var action = v.edit(v.hull,false);
        action.preview();
        check(v.head.getParentModel()==v.model && v.model.contains(orphan),"repair older paste");
        near(visibility(v.head,v.death,599),1);
        near(visibility(v.head,v.death,601),0);
        near(visibility(v.head,v.flesh,60),0);
        action.discard();
        check(v.head.getParentModel()==clipboard && !v.model.contains(orphan)
                && orphan.getGeosetId()==8 && v.head.getVisibilityFlag()==null,"restore clipboard state on cancel");
        action.redo();
        check(v.model.contains(orphan) && v.head.getParentModel()==v.model,"reapply ownership");
    }

    static void guards() {
        Vehicle v = new Vehicle();
        var global = alpha(v.head,LINEAR);
        global.setGlobSeq(2000);
        global.addEntry(0,1.0);
        try { v.edit(null,false); throw new AssertionError("global track overwritten"); }
        catch (IllegalArgumentException e) { check(e.getMessage().contains("global"),"global warning"); }
        check(v.head.getVisibilityFlag()==global && v.torso.getGeosetAnim()==null,"atomic validation");
        try { v.edit(v.torso,false); throw new AssertionError("target reused as reference"); }
        catch (IllegalArgumentException e) { check(e.getMessage().contains("separate"),"reference guard"); }
        v.model.add(new Animation("Walk Fast",1800,2010));
        try { v.edit(null,false); throw new AssertionError("shared range overwritten"); }
        catch (IllegalArgumentException e) { check(e.getMessage().contains("overlaps"),"overlap warning"); }
        Vehicle other = new Vehicle();
        EditableModel clip = new EditableModel();
        Geoset extra = part(clip,"Chassis.blp",other.body);
        extra.setMaterial(other.hull.getMaterial());
        new ViewportTransferHandler().pasteGeosets(clip,other.model);
        check(other.hull.getVertices().size()==6 && extra.getVertex(0).getGeoset()==other.hull
                && other.hull.getTriangle(1).getGeoset()==other.hull, "merged paste references point to receiver");
    }

    static void roundTrip() throws Exception {
        for (String ext : List.of(".mdx",".mdl")) {
            Vehicle v = new Vehicle();
            v.edit(null,false).redo();
            var path = Files.createTempFile("rms-driver",ext);
            try {
                v.model.printTo(path.toFile(),false);
                check(v.hull.getGeosetAnim()==null,"saving should not attach driver visibility to chassis");
                var copy = EditableModel.read(path.toFile());
                check(copy.getGeosetsSize()==3 && copy.getGeosetAnims().size()==2,"saved geometry and visibility "+ext);
                for (int i : List.of(1,2)) {
                    Geoset g = copy.getGeoset(i);
                    near(visibility(g,copy.getAnim(0),110),1);
                    near(visibility(g,copy.getAnim(1),999),0);
                    near(visibility(g,copy.getAnim(2),100),0);
                    near(visibility(g,copy.getAnim(3),100),0);
                    near(visibility(g,copy.getAnim(5),100),1);
                    check("Driver".equals(g.getVertex(0).getLinks().get(0).bone.getName()),"saved rig "+ext);
                }
                near(visibility(copy.getGeoset(0),copy.getAnim(3),200),1);
            } finally { Files.deleteIfExists(path); }
        }
    }

    public static void main(String[] args) throws Exception {
        vehicleAndDriver();
        layerAndFallback();
        olderPaste();
        guards();
        roundTrip();
        System.out.println("PASS " + checks + " replacement driver and decay checks");
    }
}
