package com.etherstories.ecosui.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;

/** Bounded disk artwork cache; historical artwork never triggers a network request. */
final class MusicCoverCache {
    private static final int MAX_FILES=512,MAX_BYTES=256*1024;
    private static final long MAX_TOTAL=64L*1024*1024;
    private static final Path DIR=MusicHistory.root().resolve("covers");
    private static final LinkedHashMap<String,ResourceLocation> textures=new LinkedHashMap<>(32,.75f,true);
    private static final Set<String> misses=new HashSet<>();
    private static final Set<String> pending=ConcurrentHashMap.newKeySet();
    private static final ExecutorService worker=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(8),r->{Thread t=new Thread(r,"ECOS cover cache");t.setDaemon(true);return t;},new ThreadPoolExecutor.AbortPolicy());
    private static boolean valid(String key){return key!=null&&key.matches("[0-9a-f]{64}");}
    static boolean exists(String key){return valid(key)&&Files.isRegularFile(DIR.resolve(key+".png"));}
    static void store(String key,byte[] bytes){schedule(key,()->bytes);}
    static void fetch(String key,java.net.URI target){schedule(key,()->{
        var connection=(javax.net.ssl.HttpsURLConnection)target.toURL().openConnection();
        connection.setInstanceFollowRedirects(false);connection.setConnectTimeout(4000);connection.setReadTimeout(4000);
        try{
            if(connection.getResponseCode()!=200)return null;
            try(var in=connection.getInputStream()){return in.readNBytes(2_000_001);}
        }finally{connection.disconnect();}
    });}
    private interface Source{byte[] read()throws Exception;}
    private static void schedule(String key,Source source){
        if(!valid(key)||exists(key)||!pending.add(key))return;
        try{worker.execute(()->{
            try{
                byte[] bytes=source.read();
                if(bytes==null||bytes.length>2_000_000)return;
                BufferedImage scaled=new BufferedImage(128,128,BufferedImage.TYPE_INT_ARGB);
                try(var stream=new javax.imageio.stream.MemoryCacheImageInputStream(new java.io.ByteArrayInputStream(bytes))){
                    var readers=ImageIO.getImageReaders(stream);if(!readers.hasNext())return;
                    var reader=readers.next();
                    try{
                        reader.setInput(stream,true,true);
                        int w=reader.getWidth(0),h=reader.getHeight(0);
                        if(w<1||h<1||w>2048||h>2048)return;
                        var image=reader.read(0);var canvas=scaled.createGraphics();
                        try{canvas.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);canvas.drawImage(image,0,0,128,128,null);}
                        finally{canvas.dispose();image.flush();}
                    }finally{reader.dispose();}
                }
                Files.createDirectories(DIR);
                Path path=DIR.resolve(key+".png"),temp=DIR.resolve(key+".tmp");
                try{
                    if(!ImageIO.write(scaled,"png",temp.toFile())||Files.size(temp)>MAX_BYTES)return;
                    try{Files.move(temp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
                    catch(AtomicMoveNotSupportedException ex){Files.move(temp,path,StandardCopyOption.REPLACE_EXISTING);}
                }finally{scaled.flush();Files.deleteIfExists(temp);}
                prune();
                Minecraft.getInstance().execute(()->misses.remove(key));
            }catch(Exception ignored){}finally{pending.remove(key);}
        });}catch(RejectedExecutionException ex){pending.remove(key);}
    }
    static boolean draw(GuiGraphics g,String key,int x,int y,int size){
        if(size<=0||!valid(key))return false;
        ResourceLocation id=textures.get(key);
        if(id==null){
            if(misses.contains(key))return false;
            Path path=DIR.resolve(key+".png");
            try{
                if(!Files.isRegularFile(path)||Files.size(path)>MAX_BYTES){miss(key);return false;}
                byte[] data=Files.readAllBytes(path);
                if(data.length<24||data[0]!=(byte)0x89||data[1]!=80||data[2]!=78||data[3]!=71
                        ||java.nio.ByteBuffer.wrap(data,16,4).getInt()!=128||java.nio.ByteBuffer.wrap(data,20,4).getInt()!=128){miss(key);return false;}
                NativeImage image=NativeImage.read(data);
                id=Minecraft.getInstance().getTextureManager().register("ecos_music_cached",new DynamicTexture(image));
                textures.put(key,id);
                if(textures.size()>32){
                    var it=textures.entrySet().iterator();var old=it.next();
                    Minecraft.getInstance().getTextureManager().release(old.getValue());it.remove();
                }
                try{Files.setLastModifiedTime(path,java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()));}catch(Exception ignored){}
            }catch(Exception|LinkageError ex){miss(key);return false;}
        }
        g.blit(id,x,y,size,size,0f,0f,128,128,128,128);
        return true;
    }
    private static void miss(String key){if(misses.size()>1024)misses.clear();misses.add(key);}
    private static void prune()throws Exception{
        List<Path> files;
        try(var stream=Files.list(DIR)){files=stream.filter(p->p.getFileName().toString().matches("[0-9a-f]{64}[.]png")).sorted(Comparator.comparingLong(MusicCoverCache::modified)).toList();}
        long total=0;for(Path p:files)total+=Files.size(p);
        int count=files.size();
        for(Path p:files){if(count<=MAX_FILES&&total<=MAX_TOTAL)break;long size=Files.size(p);if(Files.deleteIfExists(p)){count--;total-=size;}}
    }
    private static long modified(Path p){try{return Files.getLastModifiedTime(p).toMillis();}catch(Exception ex){return 0;}}
    static void releaseTextures(){
        for(var id:textures.values())Minecraft.getInstance().getTextureManager().release(id);
        textures.clear();misses.clear();
    }
}
