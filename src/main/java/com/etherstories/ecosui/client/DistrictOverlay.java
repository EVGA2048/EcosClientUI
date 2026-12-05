package com.etherstories.ecosui.client;

import com.etherstories.ecosui.EcosUi;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.PoseStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import java.util.ArrayList;
import java.util.List;
import static com.etherstories.ecosui.client.UiDocument.*;

@EventBusSubscriber(modid=EcosUi.MODID,value=Dist.CLIENT)
public final class DistrictOverlay {
    record Point(int x,int z){}
    private static JsonObject draft=new JsonObject();
    static void accept(JsonObject o){draft=o;}
    static void clear(){draft=new JsonObject();}
    static List<Point> points(JsonObject o){
        List<Point> result=new ArrayList<>();
        for(var e:array(o,"points")){
            if(result.size()>=128)break;
            try{
                var p=e.getAsJsonArray();
                int x=p.get(0).getAsInt(),z=p.get(1).getAsInt();
                if(Math.abs((long)x)<=30000000&&Math.abs((long)z)<=30000000)result.add(new Point(x,z));
            }catch(RuntimeException ignored){}
        }
        return result;
    }
    @SubscribeEvent public static void render(RenderLevelStageEvent e){
        if(e.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES||!UiClient.active())return;
        var mc=Minecraft.getInstance();
        if(mc.level==null||mc.player==null||mc.options.hideGui||
                !mc.level.dimension().location().toString().equals(string(draft,"dimension","")))return;
        var pts=points(draft);if(pts.isEmpty())return;
        var camera=e.getCamera().getPosition();
        var stack=e.getPoseStack();
        var buffers=mc.renderBuffers().bufferSource();
        VertexConsumer out=buffers.getBuffer(RenderType.lines());
        double y=integer(draft,"y",64,-2048,2048)+.1;
        stack.pushPose();
        try{
            for(int i=0;i<pts.size();i++){
                Point a=pts.get(i);
                double ax=a.x+.5-camera.x,az=a.z+.5-camera.z,ay=y-camera.y;
                line(stack,out,ax,ay,az,ax,ay+12,az);
                if(i+1<pts.size()||flag(draft,"closed",false)){
                    Point b=pts.get((i+1)%pts.size());
                    line(stack,out,ax,ay,az,b.x+.5-camera.x,ay,b.z+.5-camera.z);
                    line(stack,out,ax,ay+12,az,b.x+.5-camera.x,ay+12,b.z+.5-camera.z);
                }
            }
        }finally{stack.popPose();buffers.endBatch(RenderType.lines());}
    }
    private static void line(PoseStack stack,VertexConsumer out,double x,double y,double z,double xx,double yy,double zz){
        double dx=xx-x,dy=yy-y,dz=zz-z,len=Math.sqrt(dx*dx+dy*dy+dz*dz);
        if(len==0)return;
        var pose=stack.last();
        float nx=(float)(dx/len),ny=(float)(dy/len),nz=(float)(dz/len);
        out.addVertex(pose,(float)x,(float)y,(float)z).setColor(105,155,255,235).setNormal(pose,nx,ny,nz);
        out.addVertex(pose,(float)xx,(float)yy,(float)zz).setColor(105,155,255,235).setNormal(pose,nx,ny,nz);
    }
}
