package com.etherstories.ecosui.client;

import com.google.gson.JsonObject;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.fml.ModList;
import java.lang.reflect.Field;
import java.util.Objects;
import static com.etherstories.ecosui.client.UiDocument.*;

/** Read-only mirror of AllMusic. Audio and its lifecycle remain owned by AllMusic. */
final class EcosMusic {
    private static JsonObject state=new JsonObject();
    private static long received, changed, lyricChanged;
    private static String track="";
    private static byte[] previousSource;
    private static byte[] installedSource;
    private static Field hudField, imageField, readyField, infoField, lyricField, translationField;
    private static boolean reflectionChecked;
    private static String attempted="";

    private EcosMusic() {}

    static void accept(JsonObject next) {
        String id=flag(next,"playing",false)?string(next,"id","")+"|"+string(next,"cover",""):"";
        if(!id.equals(track)) {
            if(installedSource!=null)previousSource=installedSource;
            installedSource=null;track=id; changed=System.nanoTime();attempted="";
        }
        if(!string(state,"lyric","").equals(string(next,"lyric","")))lyricChanged=System.nanoTime();
        state=next;received=System.nanoTime();
        MusicHistory.observe(next);
        captureCover();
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
        return playing()&&!muted()&&MusicCoverCache.draw(g,MusicHistory.coverKey(state),x,y,size);
    }
    private static void captureCover(){
        if(!playing()||muted())return;
        String key=MusicHistory.coverKey(state);
        if(key.isBlank()||MusicCoverCache.exists(key))return;
        try {
            Object h=hud();
            if(matches(h)&&readyField.getBoolean(h)){
                byte[] data=(byte[])imageField.get(h);
                if(data!=null&&data!=previousSource&&data!=installedSource&&data.length<=2_000_000
                        &&data.length>=24&&data[0]==(byte)0x89&&data[1]==80&&data[2]==78&&data[3]==71){
                    int w=java.nio.ByteBuffer.wrap(data,16,4).getInt(),he=java.nio.ByteBuffer.wrap(data,20,4).getInt();
                    if(w>0&&he>0&&w<=1024&&he<=1024){installedSource=data;MusicCoverCache.store(key,data.clone());}
                }
            }
        }catch(Exception|LinkageError ignored){}
        if(System.nanoTime()-changed>1_500_000_000L&&!track.equals(attempted)
                &&flag(object(UiCache.definition(),"music"),"cdnFallback",true))requestCover(key);
    }
    // Only known music CDN, no redirects or arbitrary host requests.
    private static void requestCover(String key){
        attempted=track;
        try{
            java.net.URI uri=java.net.URI.create(value("cover"));
            String host=uri.getHost();
            if(host==null||!host.toLowerCase(java.util.Locale.ROOT).matches("p[0-9]+[.]music[.]126[.]net")
                    ||uri.getUserInfo()!=null||(uri.getPort()!=-1&&uri.getPort()!=443))return;
            if("http".equalsIgnoreCase(uri.getScheme()))uri=new java.net.URI("https",null,host,-1,uri.getPath(),uri.getQuery(),null);
            if("https".equalsIgnoreCase(uri.getScheme()))MusicCoverCache.fetch(key,uri);
        }catch(Exception ignored){}
    }
    static void clear(){
        attempted="";state=new JsonObject();track="";previousSource=null;installedSource=null;received=changed=lyricChanged=0;
        MusicHistory.end();MusicCoverCache.releaseTextures();
    }
}
