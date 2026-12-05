package com.etherstories.ecosui.client;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.fml.ModList;
import java.lang.reflect.Field;
import java.util.Objects;
import static com.etherstories.ecosui.client.UiDocument.*;

/** Read-only mirror of AllMusic. Audio and its lifecycle remain owned by AllMusic. */
final class EcosMusic {
    private static JsonObject state=new JsonObject();
    private static long received, changed, lyricChanged;
    private static String track="", coverKey="";
    private static ResourceLocation texture;
    private static byte[] previousSource;
    private static byte[] installedSource;
    private static Field hudField, imageField, readyField, infoField, lyricField, translationField;
    private static boolean reflectionChecked;
    private static String attempted="";
    private static long generation;
    private static int textureW,textureH;
    private EcosMusic() {}

    static void accept(JsonObject next) {
        String id=flag(next,"playing",false)?string(next,"id","")+"|"+string(next,"cover",""):"";
        if(!id.equals(track)) {
            if(installedSource!=null)previousSource=installedSource;
            release(); track=id; changed=System.nanoTime();attempted="";generation++;
        }
        if(!string(state,"lyric","").equals(string(next,"lyric","")))lyricChanged=System.nanoTime();
        state=next;received=System.nanoTime();
    }
    static boolean available(){return flag(state,"available",false);}
    static boolean playing(){return flag(state,"playing",false) && System.nanoTime()-received<3_000_000_000L;}
    static boolean muted(){return flag(state,"muted",false);}
    static String value(String key){return string(state,key,"");}
    static long number(String key) {
        try {return Math.max(0,state.get(key).getAsLong());} catch(RuntimeException ex){return 0;}
    }
    static long duration(){return number("duration");}
    static long position(){
        long p=number("position"),total=duration();
        if(playing()&&total>0)p+=Math.min(500,Math.max(0,(System.nanoTime()-received)/1_000_000));
        return total>0?Math.min(total,p):p;
    }
    static String time(long ms){long s=ms/1000;return String.format(java.util.Locale.ROOT,"%d:%02d",s/60,s%60);}
    static double lyricEnter(){return Motion.ease(Motion.progress(lyricChanged,System.nanoTime(),180));}

    private static Field field(Class<?> type,String name)throws ReflectiveOperationException{
        Field f=type.getDeclaredField(name);f.setAccessible(true);return f;
    }
    private static Object hud() throws ReflectiveOperationException {
        if(!reflectionChecked){
            reflectionChecked=true;
            if(!ModList.get().isLoaded("allmusic_client"))return null;
            Class<?> core=Class.forName("com.coloryr.allmusic.client.core.AllMusicCore");
            Class<?> h=Class.forName("com.coloryr.allmusic.client.core.AllMusicHud");
            hudField=field(core,"hud");imageField=field(h,"sourceImage");readyField=field(h,"haveImg");
            infoField=field(h,"info");lyricField=field(h,"lyric");translationField=field(h,"lyricTran");
        }
        return hudField==null?null:hudField.get(null);
    }
    private static boolean matches(Object h)throws ReflectiveOperationException{
        String title=value("name");
        return h!=null && !title.isBlank() && Objects.toString(infoField.get(h),"").contains(title);
    }
    /** Prefer the actual received client lyric when the same song is identified. */
    static String lyric(boolean translated) {
        if(!muted()&&playing())try{
            Object h=hud();
            if(matches(h)){
                String local=Objects.toString((translated?translationField:lyricField).get(h),"");
                if(!local.isBlank())return local;
            }
        }catch(ReflectiveOperationException|RuntimeException|LinkageError ignored){}
        return value(translated?"translation":"lyric");
    }
    static boolean cover(GuiGraphics g,int x,int y,int size) {
        if(!playing()||muted()||size<=0||value("cover").isBlank())return false;
        try {
            Object h=hud();
            if(matches(h)&&readyField.getBoolean(h)) {
                byte[] data=(byte[])imageField.get(h);
                if(data!=null && data!=previousSource && data!=installedSource && data.length<=2_000_000) {
                    // AllMusic has already decoded and resized the remote image; only use its PNG.
                    if(data.length>=24 && data[0]==(byte)0x89 && data[1]==80 && data[2]==78 && data[3]==71){
                        int w=java.nio.ByteBuffer.wrap(data,16,8).getInt();
                        int he=java.nio.ByteBuffer.wrap(data,20,4).getInt();
                        if(w>0&&he>0&&w<=1024&&he<=1024){
                            NativeImage img=NativeImage.read(data);
                            release();
                            textureW=img.getWidth();textureH=img.getHeight();
                            texture=Minecraft.getInstance().getTextureManager().register("ecos_music_cover",new DynamicTexture(img));
                            installedSource=data;
                            coverKey=track;
                        }
                    }
                }
            }
        }catch(Exception|LinkageError ignored){}
        if(texture==null||!track.equals(coverKey)){
            if(System.nanoTime()-changed>1_500_000_000L && !track.equals(attempted)
                    && flag(object(UiCache.definition(),"music"),"cdnFallback",true))requestCover();
            return false;
        }
        g.blit(texture,x,y,size,size,0f,0f,textureW,textureH,textureW,textureH);
        return true;
    }
    // Only a known music CDN is allowed; no redirects or arbitrary host requests.
    private static void requestCover(){
        attempted=track;
        String url=value("cover");
        java.net.URI uri;
        try {
            uri=java.net.URI.create(url);
            String host=uri.getHost();
            if(host==null||!host.toLowerCase(java.util.Locale.ROOT).matches("p[0-9]+[.]music[.]126[.]net")
                    || uri.getUserInfo()!=null || (uri.getPort()!=-1 && uri.getPort()!=443))return;
            if("http".equalsIgnoreCase(uri.getScheme()))uri=new java.net.URI("https",null,host,-1,uri.getPath(),uri.getQuery(),null);
            if(!"https".equalsIgnoreCase(uri.getScheme()))return;
        }catch(Exception ex){return;}
        final java.net.URI target=uri;
        final String key=track;
        final long token=generation;
        java.util.concurrent.CompletableFuture.runAsync(()->{
            try {
                var connection=(javax.net.ssl.HttpsURLConnection)target.toURL().openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(4000);connection.setReadTimeout(4000);
                byte[] bytes;
                try{
                    if(connection.getResponseCode()!=200)return;
                    try(var in=connection.getInputStream()){bytes=in.readNBytes(1_500_001);}
                }finally{connection.disconnect();}
                if(bytes.length>1_500_000)return;
                java.awt.image.BufferedImage scaled=new java.awt.image.BufferedImage(128,128,java.awt.image.BufferedImage.TYPE_INT_ARGB);
                try(var stream=new javax.imageio.stream.MemoryCacheImageInputStream(new java.io.ByteArrayInputStream(bytes))){
                    var readers=javax.imageio.ImageIO.getImageReaders(stream);
                    if(!readers.hasNext())return;
                    var reader=readers.next();
                    try{
                        reader.setInput(stream,true,true);
                        int w=reader.getWidth(0),h=reader.getHeight(0);
                        if(w<=0||h<=0||w>2048||h>2048)return;
                        var src=reader.read(0);
                        var canvas=scaled.createGraphics();
                        try{canvas.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                            canvas.drawImage(src,0,0,128,128,null);
                        }finally{canvas.dispose();src.flush();}
                    }finally{reader.dispose();}
                }
                int[] pixels=scaled.getRGB(0,0,128,128,null,0,128);
                Minecraft.getInstance().execute(()->{
                    if(token!=generation||!key.equals(track)||texture!=null||muted())return;
                    NativeImage image=new NativeImage(128,128,false);
                    for(int i=0;i<pixels.length;i++){
                        int argb=pixels[i];
                        image.setPixelRGBA(i%128,i/128,(argb&0xff00ff00)|((argb&0xff)<<16)|((argb>>>16)&0xff));
                    }
                    textureW=textureH=128;
                    texture=Minecraft.getInstance().getTextureManager().register("ecos_music_cover",new DynamicTexture(image));
                    coverKey=key;
                });
            }catch(Exception ignored){}
        });
    }
    private static void release(){
        if(texture!=null)Minecraft.getInstance().getTextureManager().release(texture);
        texture=null;coverKey="";installedSource=null;
    }
    static void clear(){
        generation++;attempted="";release();state=new JsonObject();track="";previousSource=null;received=changed=lyricChanged=0;
    }
}
