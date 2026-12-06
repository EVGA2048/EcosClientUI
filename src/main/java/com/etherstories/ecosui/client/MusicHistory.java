package com.etherstories.ecosui.client;

import com.google.gson.*;
import net.neoforged.fml.loading.FMLPaths;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import static com.etherstories.ecosui.client.UiDocument.*;

/** Locally observed playback, independent of the server's in-memory queue. */
final class MusicHistory {
    static final int LIMIT=200;
    private static final Gson GSON=new Gson();
    private static final Path ROOT=FMLPaths.CONFIGDIR.get().resolve("ecos-music");
    private static Path file;
    private static String source="", active="";
    private static long lastPosition;
    private static final ArrayList<Entry> entries=new ArrayList<>();
    record Entry(String id,String api,String name,String artist,String album,String caller,String cover,long observed,long start) {}
    static Path root(){return ROOT;}
    static String hash(String value){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(Exception ex){throw new IllegalStateException(ex);}
    }
    static String coverKey(JsonObject state){
        String url=string(state,"cover","");
        return url.isBlank()?"":hash(url);
    }
    static void select(String server){
        if(file!=null&&source.equals(server))return;
        source=server;file=ROOT.resolve(hash(server)+".json");end();
        loadAll();
    }
    /**
     * 历史记录按连接地址分文件保存，但 FRP 端口、内网/公网地址都会变，只读当前地址的文件会让
     * 玩家换个入口就看不到记录。本地播放历史本质上是“这台客户端听过什么”，所以把所有分片合并展示。
     */
    private static void loadAll(){
        LinkedHashMap<String,Entry> merged=new LinkedHashMap<>();
        try(DirectoryStream<Path> stream=Files.newDirectoryStream(ROOT,"*.json")){
            for(Path path:stream){
                try{
                    if(Files.size(path)>2_000_000)continue;
                    var data=JsonParser.parseString(Files.readString(path,StandardCharsets.UTF_8)).getAsJsonArray();
                    for(var element:data){
                        try{
                            Entry e=GSON.fromJson(element,Entry.class);
                            if(e!=null&&e.id()!=null&&!e.id().isBlank()&&e.name()!=null&&e.observed()>0){
                                String key=Objects.toString(e.id(),"")+'\u0000'+Objects.toString(e.api(),"")+'\u0000'
                                        +Objects.toString(e.name(),"")+'\u0000'+Objects.toString(e.caller(),"")+'\u0000'+e.start();
                                merged.putIfAbsent(key,e);
                            }
                        }catch(RuntimeException ignored){}
                    }
                }catch(Exception ignored){}
            }
        }catch(Exception ignored){}
        ArrayList<Entry> sorted=new ArrayList<>(merged.values());
        sorted.sort(Comparator.comparingLong(Entry::observed).reversed());
        entries.clear();
        for(Entry e:sorted){
            if(entries.size()>=LIMIT)break;
            entries.add(e);
        }
    }
    static void end(){active="";lastPosition=0;}
    static List<Entry> entries(){return List.copyOf(entries);}
    static int size(){return entries.size();}
    static void observe(JsonObject state){
        if(file==null)return;
        if(!flag(state,"playing",false)){end();return;}
        String id=string(state,"id",""),name=string(state,"name","");
        if(id.isBlank()||name.isBlank())return;
        String caller=string(state,"caller","");
        String api=string(state,"api","");
        String key=api+"\u0000"+id+"\u0000"+name+"\u0000"+caller;
        long now=System.currentTimeMillis(),position=0;
        try{position=Math.max(0,state.get("position").getAsLong());}catch(RuntimeException ignored){}
        long start=now-Math.min(position,86400000L);
        boolean reset=key.equals(active)&&position+2500<lastPosition&&lastPosition>5000;
        if(key.equals(active)&&!reset){lastPosition=position;return;}
        boolean reconnect=active.isBlank();
        active=key;lastPosition=position;
        if(reconnect&&!entries.isEmpty()){
            Entry e=entries.getFirst();
            if(id.equals(e.id())&&api.equals(Objects.toString(e.api(),""))&&name.equals(e.name())&&caller.equals(e.caller())&&Math.abs(start-e.start())<10000)return;
        }
        entries.addFirst(new Entry(id,api,name,string(state,"artist",""),string(state,"album",""),caller,coverKey(state),now,start));
        while(entries.size()>LIMIT)entries.removeLast();
        persist();
    }
    private static void persist(){
        try{
            Files.createDirectories(ROOT);
            Path temp=file.resolveSibling(file.getFileName()+".tmp");
            Files.writeString(temp,GSON.toJson(entries),StandardCharsets.UTF_8);
            try{Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException ex){Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);}
        }catch(Exception ex){org.slf4j.LoggerFactory.getLogger("ecos-ui").warn("无法保存播放历史",ex);}
    }
}
