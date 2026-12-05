package com.etherstories.ecosui.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** Read-only map provider. Never requests chunks from the server or modifies a map mod's cache. */
final class DistrictMapTerrain implements AutoCloseable {
    private static final int TILE=64, MAX_TILES=256;
    private static final ResourceLocation IMAGE=ResourceLocation.fromNamespaceAndPath("ecos_ui","district_terrain");
    private DynamicTexture localTexture;
    private ClientLevel level;
    private long sampled;
    private double lastX,lastZ,lastScale;
    private int lastW,lastH;
    private boolean localAvailable, xaeroChecked, xaeroDisabled;
    private Method session,usable,processor,world,mapWorld,currentDimension,dimId,chunk,leaf,uploaded,textureId,caveLayer;
    private record Tile(int id,float x,float y,float w) {}

    private boolean discoverXaero(){
        if(xaeroChecked)return !xaeroDisabled;
        xaeroChecked=true;
        try{
            Class<?> s=Class.forName("xaero.map.WorldMapSession");
            Class<?> p=Class.forName("xaero.map.MapProcessor");
            Class<?> mw=Class.forName("xaero.map.world.MapWorld");
            Class<?> md=Class.forName("xaero.map.world.MapDimension");
            Class<?> c=Class.forName("xaero.map.region.MapTileChunk");
            Class<?> t=Class.forName("xaero.map.region.texture.LeafRegionTexture");
            session=s.getMethod("getCurrentSession");usable=s.getMethod("isUsable");
            processor=s.getMethod("getMapProcessor");world=p.getMethod("getWorld");
            mapWorld=p.getMethod("getMapWorld");currentDimension=mw.getMethod("getCurrentDimension");
            dimId=md.getMethod("getDimId");caveLayer=p.getMethod("getCurrentCaveLayer");
            chunk=p.getMethod("getMapChunk",int.class,int.class,int.class);
            leaf=c.getMethod("getLeafTexture");uploaded=t.getMethod("isUploaded");textureId=t.getMethod("getGlColorTexture");
            return true;
        }catch(ReflectiveOperationException|LinkageError ex){xaeroDisabled=true;return false;}
    }

    String draw(GuiGraphics g,int x,int y,int w,int h,double cx,double cz,double scale,String dimension){
        ClientLevel current=Minecraft.getInstance().level;
        if(current==null||!current.dimension().location().toString().equals(dimension)){
            close();return "坐标网格";
        }
        if(level!=current){close();level=current;}
        if(w<1||h<1||!Double.isFinite(scale)||scale<=0)return "坐标网格";
        try{updateLocal(current,w,h,cx,cz,scale);}
        catch(RuntimeException|LinkageError ex){releaseTexture();localAvailable=false;sampled=System.nanoTime();}
        if(localAvailable&&localTexture!=null){
            int iw=localTexture.getPixels().getWidth(),ih=localTexture.getPixels().getHeight();
            g.blit(IMAGE,x,y,w,h,0f,0f,iw,ih,iw,ih);
        }
        List<Tile> tiles=xaeroTiles(current,x,y,w,h,cx,cz,scale);
        if(!tiles.isEmpty()){
            g.flush();
            int previous=RenderSystem.getShaderTexture(0);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            try{
                RenderSystem.setShader(GameRenderer::getPositionTexShader);
                var pose=g.pose().last().pose();
                for(Tile t:tiles){
                    RenderSystem.setShaderTexture(0,t.id);
                    var b=Tesselator.getInstance().begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX);
                    b.addVertex(pose,t.x,t.y+t.w,0).setUv(0,1);
                    b.addVertex(pose,t.x+t.w,t.y+t.w,0).setUv(1,1);
                    b.addVertex(pose,t.x+t.w,t.y,0).setUv(1,0);
                    b.addVertex(pose,t.x,t.y,0).setUv(0,0);
                    BufferUploader.drawWithShader(b.buildOrThrow());
                }
            }finally{RenderSystem.setShaderTexture(0,previous);RenderSystem.disableBlend();}
        }
        return !tiles.isEmpty()?"Xaero World Map":localAvailable?"已加载地形":"坐标网格";
    }

    private List<Tile> xaeroTiles(ClientLevel current,int x,int y,int w,int h,double cx,double cz,double scale){
        if(!discoverXaero())return List.of();
        int minX=(int)Math.floor((cx-w/(2*scale))/TILE),maxX=(int)Math.floor((cx+w/(2*scale))/TILE);
        int minZ=(int)Math.floor((cz-h/(2*scale))/TILE),maxZ=(int)Math.floor((cz+h/(2*scale))/TILE);
        if((long)(maxX-minX+1)*(maxZ-minZ+1)>MAX_TILES)return List.of();
        try{
            Object s=session.invoke(null);
            if(s==null||!Boolean.TRUE.equals(usable.invoke(s)))return List.of();
            Object p=processor.invoke(s);
            if(p==null||world.invoke(p)!=current)return List.of();
            Object mw=mapWorld.invoke(p);
            Object dim=mw==null?null:currentDimension.invoke(mw);
            if(dim==null||!current.dimension().equals(dimId.invoke(dim)))return List.of();
            int layer=(int)caveLayer.invoke(p);
            List<Tile> tiles=new ArrayList<>();
            for(int tz=minZ;tz<=maxZ;tz++)for(int tx=minX;tx<=maxX;tx++){
                Object c=chunk.invoke(p,layer,tx,tz);
                if(c==null)continue;
                Object tex=leaf.invoke(c);
                if(tex==null||!Boolean.TRUE.equals(uploaded.invoke(tex)))continue;
                int id=(int)textureId.invoke(tex);
                if(id<=0)continue;
                tiles.add(new Tile(id,(float)(x+w/2.0+(tx*TILE-cx)*scale),
                        (float)(y+h/2.0+(tz*TILE-cz)*scale),(float)(TILE*scale)));
            }
            return tiles;
        }catch(ReflectiveOperationException|RuntimeException|LinkageError ex){return List.of();}
    }

    private void updateLocal(ClientLevel current,int w,int h,double cx,double cz,double scale){
        long now=System.nanoTime();
        if(localTexture!=null&&lastW==w&&lastH==h&&lastX==cx&&lastZ==cz&&lastScale==scale&&now-sampled<1_000_000_000L)return;
        // Throttle changing viewports as well. Do not draw old samples at the new coordinates.
        if(now-sampled<125_000_000L){
            localAvailable=lastW==w&&lastH==h&&lastX==cx&&lastZ==cz&&lastScale==scale&&localAvailable;
            return;
        }
        sampled=now;lastW=w;lastH=h;lastX=cx;lastZ=cz;lastScale=scale;
        int iw=Math.min(128,Math.max(1,(w+2)/3)),ih=Math.min(96,Math.max(1,(h+2)/3));
        if(localTexture==null||localTexture.getPixels().getWidth()!=iw||localTexture.getPixels().getHeight()!=ih){
            releaseTexture();
            localTexture=new DynamicTexture(new NativeImage(iw,ih,false));
            Minecraft.getInstance().getTextureManager().register(IMAGE,localTexture);
        }
        NativeImage image=localTexture.getPixels();localAvailable=false;
        BlockPos.MutableBlockPos pos=new BlockPos.MutableBlockPos();
        for(int v=0;v<ih;v++)for(int u=0;u<iw;u++){
            int wx=(int)Math.floor(cx+((u+.5)*w/iw-w/2.0)/scale);
            int wz=(int)Math.floor(cz+((v+.5)*h/ih-h/2.0)/scale);
            int color=0;
            if(Math.abs((long)wx)>30000000||Math.abs((long)wz)>30000000){image.setPixelRGBA(u,v,0);continue;}
            var c=current.getChunkSource().getChunk(wx>>4,wz>>4,ChunkStatus.FULL,false);
            if(c!=null){
                int wy=c.getHeight(Heightmap.Types.WORLD_SURFACE,wx&15,wz&15);
                if(wy>=current.getMinBuildHeight()&&wy<current.getMaxBuildHeight()){
                    for(int depth=0;depth<8&&wy-depth>=current.getMinBuildHeight();depth++){
                        pos.set(wx,wy-depth,wz);
                        var state=c.getBlockState(pos);
                        MapColor map=state.getMapColor(current,pos);
                        if(map==MapColor.NONE)continue;
                        int rgb=map.col;
                        color=0xff000000|((rgb&255)<<16)|(rgb&0xff00)|((rgb>>>16)&255);
                        localAvailable=true;break;
                    }
                }
            }
            image.setPixelRGBA(u,v,color);
        }
        localTexture.upload();
    }

    private void releaseTexture(){
        if(localTexture!=null){Minecraft.getInstance().getTextureManager().release(IMAGE);localTexture=null;}
    }
    @Override public void close(){releaseTexture();level=null;sampled=0;localAvailable=false;}
}
