package com.etherstories.ecosui.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.neoforged.fml.loading.FMLPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.HexFormat;

/** Definition cache and local application date, isolated by server address. */
public final class UiCache {
    private static final Gson GSON=new GsonBuilder().setPrettyPrinting().create();
    private static final Path DIR=FMLPaths.CONFIGDIR.get().resolve("ecos-ui-cache");
    private static String source="";
    private static Path file;
    private static String version="",sequence="";
    private static LocalDate applied,published;
    private static JsonObject definition=new JsonObject();

    static synchronized void selectServer(String address){
        if(file!=null&&source.equals(address))return;
        source=address;
        version="";sequence="";applied=null;published=null;definition=new JsonObject();file=null;
        try{
            String key=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(address.getBytes(StandardCharsets.UTF_8)));
            file=DIR.resolve(key+".json");
            if(!Files.isRegularFile(file))return;
            JsonObject root=JsonParser.parseString(Files.readString(file,StandardCharsets.UTF_8)).getAsJsonObject();
            if(!root.has("definition")||!root.get("definition").isJsonObject())return;
            String hash=UiDocument.string(root,"version","");
            if(!hash.matches("[0-9a-f]{16}"))return;
            JsonObject def=root.getAsJsonObject("definition");
            new UiDocument(def);
            version=hash;definition=def;
            String savedSequence=UiDocument.string(root,"sequence","");
            if(DefinitionRevision.valid(savedSequence)){
                try{applied=LocalDate.parse(UiDocument.string(root,"appliedDate",""));sequence=savedSequence;published=DefinitionRevision.parseDate(UiDocument.string(root,"publicationDate",""));}
                catch(RuntimeException ignored){sequence="";applied=null;}
            }
        }catch(Exception ex){version="";sequence="";applied=null;published=null;definition=new JsonObject();}
    }
    public static synchronized String version(){return version;}
    public static synchronized JsonObject definition(){return definition;}
    public static synchronized String revision(){return DefinitionRevision.format(sequence,applied,published);}
    public static synchronized void save(String hash,JsonObject def,String nextSequence,String publicationDate){
        if(!DefinitionRevision.valid(nextSequence))nextSequence="";
        LocalDate nextDate=DefinitionRevision.appliedDate(version,sequence,applied,hash,nextSequence,LocalDate.now());
        LocalDate nextPublished=DefinitionRevision.parseDate(publicationDate);
        version=hash;definition=def;sequence=nextSequence;applied=nextDate;published=nextPublished;
        persist();
    }
    private static void persist(){
        if(file==null)return;
        JsonObject root=new JsonObject();
        root.addProperty("version",version);root.add("definition",definition);
        root.addProperty("sequence",sequence);
        if(applied!=null)root.addProperty("appliedDate",applied.toString());
        if(published!=null)root.addProperty("publicationDate",published.toString());
        try{
            Files.createDirectories(DIR);
            Path temp=file.resolveSibling(file.getFileName()+".tmp");
            Files.writeString(temp,GSON.toJson(root),StandardCharsets.UTF_8);
            try{Files.move(temp,file,java.nio.file.StandardCopyOption.ATOMIC_MOVE,java.nio.file.StandardCopyOption.REPLACE_EXISTING);}
            catch(java.nio.file.AtomicMoveNotSupportedException ex){Files.move(temp,file,java.nio.file.StandardCopyOption.REPLACE_EXISTING);}
        }catch(Exception ex){org.slf4j.LoggerFactory.getLogger("ecos-ui").warn("无法保存界面定义缓存",ex);}
    }
    private UiCache(){}
}
