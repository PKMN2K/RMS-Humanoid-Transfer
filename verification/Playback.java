package com.hiveworkshop.wc3.animation;
import com.hiveworkshop.wc3.mdl.*;
import com.hiveworkshop.wc3.mdl.render3d.RenderModel;
import com.hiveworkshop.wc3.gui.modelviewer.AnimatedRenderEnvironment;
import com.hiveworkshop.wc3.gui.modeledit.actions.newsys.ModelStructureChangeListener;
import static com.hiveworkshop.wc3.animation.TransferChecks.*;
import static com.hiveworkshop.wc3.mdl.v2.timelines.InterpolationType.*;
import java.util.LinkedHashMap;

/** Verify a full 17-joint rig through RMS playback at a different size and facing. */
public final class Playback {
    static void humanoid(EditableModel m, boolean target) {
        String[] base = target ? new String[]{"Bone_Pelvis","Bip01 Spine","Bone_Chest","Neck","Head"}
            : new String[]{"mixamorig:Hips","mixamorig:Spine","mixamorig:Spine2","mixamorig:Neck","mixamorig:Head"};
        int k = target ? 2 : 1;
        Bone hip = joint(m,base[0],null,0,0,5*k);
        Bone spine = joint(m,base[1],hip,0,0,6*k);
        Bone chest = joint(m,base[2],spine,0,0,7*k);
        Bone neck = joint(m,base[3],chest,0,0,8*k);
        joint(m,base[4],neck,0,0,9*k);
        for (int side : new int[]{-1,1}) {
            String suffix = side > 0 ? ".L" : ".R";
            String prefix = "mixamorig:" + (side > 0 ? "Left" : "Right");
            int x = target ? -k*side : 0, y = target ? 0 : side;
            Bone upper = joint(m,target?"UpperArm"+suffix:prefix+"Arm",chest,x,y,7*k);
            Bone lower = joint(m,target?"Elbow"+suffix:prefix+"ForeArm",upper,2*x,2*y,7*k);
            joint(m,target?"Wrist"+suffix:prefix+"Hand",lower,3*x,3*y,7*k);
            Bone thigh = joint(m,target?"Thigh"+suffix:prefix+"UpLeg",hip,x,y,5*k);
            Bone shin = joint(m,target?"Shin"+suffix:prefix+"Leg",thigh,x,y,3*k);
            joint(m,target?"Ankle"+suffix:prefix+"Foot",shin,x,y,k);
            if (!target) {
                AnimFlag rotation = track(upper,"Rotation",LINEAR);
                rotation.addEntry(1000,new QuaternionRotation(0,0,0,1));
                rotation.addEntry(1600,new QuaternionRotation(new Vertex(1,0,0),side*Math.PI/2));
                AnimFlag step = track(thigh,"Rotation",LINEAR);
                step.addEntry(1000,new QuaternionRotation(0,0,0,1));
                step.addEntry(1600,new QuaternionRotation(new Vertex(0,1,0),side*Math.PI/4));
            }
        }
        if (!target) {
            AnimFlag move = track(hip,"Translation",LINEAR);
            move.addEntry(1000,new Vertex(0,0,0)); move.addEntry(1600,new Vertex(3,0,0));
            m.add(new Animation("Walk",1000,1600));
        }
    }
    public static void main(String[] args) {
        EditableModel source=new EditableModel("Donor"), target=new EditableModel("Receiver");
        humanoid(source,false); humanoid(target,true);
        var matches=RigMatcher.match(source,target);
        var pairs=new LinkedHashMap<Bone,Bone>();
        matches.forEach((s,t)->pairs.put(s,t.target()));
        check(pairs.size()==17,"expected 17 joints, got "+pairs.size());
        HumanoidTransfer edit = new HumanoidTransfer(source,target,source.getAnim(0),pairs,null,true,true,ModelStructureChangeListener.DO_NOTHING);
        edit.preview();
        System.out.println(edit.report());
        RenderModel render = new RenderModel(target,null);
        Bone hip = pairs.get(source.getIdObject(0));
        Bone arm = pairs.values().stream().filter(j->j.getName().equals("UpperArm.L")).findFirst().orElseThrow();
        for (int i=0;i<=600;i+=10) {
            int time=i;
            render.refreshFromEditor(new AnimatedRenderEnvironment(){
                public int getGlobalSeqTime(int length){return 0;}
                public int getAnimationTime(){return time;}
                public Animation getCurrentAnimation(){return edit.animation();}
            }, null, null);
            render.updateNodes(false,false);
            var pos=render.getRenderNode(hip).getWorldLocation();
            near(0,pos.x); near(6*time/600.0,pos.y);
            var q=render.getRenderNode(arm).getWorldRotation();
            near(Math.sin(Math.PI*0.25*time/600.0), q.y); near(0,q.x); near(Math.cos(Math.PI*0.25*time/600.0),q.w);
        }
        edit.cancelPreview();
        check(target.getAnimsSize()==0&&target.getAllAnimFlags().isEmpty(),"cancel failed");
        System.out.println("PASS "+passed+" playback checks with 17 joints across 61 frames");
    }
}
