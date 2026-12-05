package com.etherstories.ecosui.client;

import com.google.gson.*;
import java.util.ArrayList;
import java.util.List;

/** Versioned, inert UI document. No scripts, network requests or client commands. */
final class UiDocument {
    record Block(String type, String label, int columns, int size, String style, List<String> include, List<String> exclude) {
        boolean matches(String action) {
            return (include.isEmpty() || include.contains(action)) && !exclude.contains(action);
        }
    }
    final int accent, surface, rail, ink, muted, line, hover, backdrop;
    final int maxWidth, maxHeight, railWidth, gap, openMs, pageMs, hoverMs, scrollMs, closeMs;
    final String brand, caption, close, back, empty, navigation;
    final boolean hudEnabled, cornerMark, sequenceOpen;
    final int hudDuration, regionDuration, hudMotion, hudMax, hudMargin;
    private final JsonObject root, hud;
    final int bookmarkPull, bookmarkMs, modelWidth, modelHeight;
    final boolean followMouse;
    final List<String> profileFields;
    final boolean etharia, musicEnabled, musicHome, musicHud, musicTranslation;
    final int coverSize, tickerSpeed;
    final boolean tickerEnabled;
    private final JsonObject music;

    UiDocument(JsonObject root) {
        this.root = root == null ? new JsonObject() : root;
        JsonObject t = object(this.root, "theme"), w = object(this.root, "window");
        JsonObject m = object(this.root, "motion"), l = object(this.root, "labels");
        JsonObject shell = object(this.root, "shell");
        JsonObject workspace=object(this.root,"workspace");
        music=object(this.root,"music");
        tickerEnabled=flag(shell,"ticker",true);tickerSpeed=integer(shell,"tickerSpeed",32,10,120);
        etharia="etharia".equals(string(shell,"style","etharia"));
        musicEnabled=flag(music,"enabled",true);
        musicHome=flag(music,"home",true);
        musicHud=flag(music,"hud",false);
        musicTranslation=flag(music,"translation",true);
        coverSize=integer(music,"coverSize",86,48,144);
        bookmarkPull=integer(shell,"bookmarkPull",9,0,18);
        bookmarkMs=integer(m,"bookmark",160,0,500);
        modelWidth=integer(workspace,"modelWidth",108,64,180);
        modelHeight=integer(workspace,"modelHeight",112,72,180);
        followMouse=flag(workspace,"followMouse",true);
        profileFields=strings(workspace,"fields");
        hud=object(this.root,"hud");
        hudEnabled=flag(hud,"enabled",true);
        cornerMark=flag(shell,"cornerMark",true);
        hudDuration=integer(hud,"duration",3600,1000,10000);
        regionDuration=integer(hud,"regionDuration",2800,1000,10000);
        hudMotion=integer(hud,"motion",180,0,500);
        hudMax=integer(hud,"maxVisible",3,1,5);
        hudMargin=integer(hud,"margin",10,4,24);
        accent = color(t,"accent",0xff2855d9);
        surface = color(t,"panel",0xfff5f6f8);
        rail = color(t,"panel2",0xffe6e9ee);
        ink = color(t,"text",0xff202631);
        muted = color(t,"muted",0xff596574);
        line = color(t,"line",0xffcbd1db);
        hover = color(t,"hover",0xffdbe3f5);
        backdrop = color(t,"background",0xff151c28);
        maxWidth = integer(w,"maxWidth",760,160,1600);
        maxHeight = integer(w,"maxHeight",480,120,1000);
        railWidth = integer(shell,"railWidth",112,72,220);
        gap = integer(shell,"gap",12,6,24);
        navigation = string(shell,"navigation","rail");
        brand = string(shell,"brand","ECOS");
        caption = string(shell,"caption","ETHARIA / CIVIC NETWORK");
        close = string(l,"close","关闭");
        back = string(l,"back","返回");
        empty = string(l,"empty","暂无内容");
        openMs = integer(m,"open",340,0,800);
        sequenceOpen = !"simple".equals(string(m,"openStyle","sequence"));
        closeMs = integer(m,"close",150,0,600);
        pageMs = integer(m,"page",180,0,800);
        hoverMs = integer(m,"hover",100,0,500);
        scrollMs = integer(m,"scroll",100,0,500);
    }
    List<Block> blocks(String page) {
        JsonObject templates = object(root,"templates");
        JsonArray a = array(object(templates,"pages"), page);
        if (a.isEmpty()) a = array(templates,"default");
        List<Block> out = new ArrayList<>();
        for (JsonElement item : a) {
            if (!item.isJsonObject() || out.size() >= 24) continue;
            JsonObject b = item.getAsJsonObject();
            String type = string(b,"type","");
            if (!List.of("heading","text","actions","divider","label","space","workspace","music","district","calendar","insurance","aura").contains(type)) continue;
            out.add(new Block(type,string(b,"label",""),integer(b,"columns",2,1,4),integer(b,"size",8,0,40), string(b,"style","list"), strings(b,"include"), strings(b,"exclude")));
        }
        if (out.isEmpty()) {
            out.add(new Block("heading","",1,0,"list",List.of(),List.of()));
            out.add(new Block("text","",1,0,"list",List.of(),List.of()));
            out.add(new Block("actions","",2,0,"list",List.of(),List.of()));
        }
        return out;
    }
    private static List<String> strings(JsonObject o,String key) {
        List<String> values = new ArrayList<>();
        for (JsonElement e : array(o,key)) if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) values.add(e.getAsString());
        return List.copyOf(values);
    }
    String tabCode(String id, int index) {
        return string(object(root,"navigationCodes"),id,String.format(java.util.Locale.ROOT,"%02d",index+1));
    }
    String musicLabel(String key,String fallback){return string(object(music,"labels"),key,fallback);}
    boolean hudKind(String kind) { return hudEnabled && flag(hud,kind,true); }
    String hudLabel(String key,String fallback) { return string(object(hud,"labels"),key,fallback); }
    String icon(String action) { return string(object(root,"icons"),action,""); }
    static boolean flag(JsonObject o,String key,boolean fallback) {
        try { return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsBoolean() : fallback; }
        catch(RuntimeException ex) { return fallback; }
    }
    static JsonObject object(JsonObject o,String key) {
        return o != null && o.has(key) && o.get(key).isJsonObject() ? o.getAsJsonObject(key) : new JsonObject();
    }
    static JsonArray array(JsonObject o,String key) {
        return o != null && o.has(key) && o.get(key).isJsonArray() ? o.getAsJsonArray(key) : new JsonArray();
    }
    static String string(JsonObject o,String key,String fallback) {
        try { return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : fallback; }
        catch (RuntimeException ex) { return fallback; }
    }
    static int integer(JsonObject o,String key,int fallback,int min,int max) {
        try { return Math.max(min,Math.min(max,o.get(key).getAsInt())); }
        catch (RuntimeException ex) { return fallback; }
    }
    static int color(JsonObject o,String key,int fallback) {
        try { String s = o.get(key).getAsString(); return s.matches("#[0-9a-fA-F]{6}") ? 0xff000000 | Integer.parseInt(s.substring(1),16) : fallback; }
        catch (RuntimeException ex) { return fallback; }
    }
}
