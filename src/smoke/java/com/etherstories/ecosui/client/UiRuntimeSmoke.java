package com.etherstories.ecosui.client;

import com.google.gson.JsonParser;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;

/** Runs without a game instance; checks the document and motion contract. */
public final class UiRuntimeSmoke {
    public static void main(String[] args) throws Exception {
        UiDocument fallback = new UiDocument(new JsonObject());
        check(fallback.blocks("unknown").size()==3,"fallback template");
        UiDocument doc = new UiDocument(JsonParser.parseString("""
            {"schema":2,"theme":{"accent":"#2855D9"},"motion":{"page":0,"open":9999},
             "templates":{"default":[{"type":"actions","columns":99}],
             "pages":{"overview":[{"type":"actions","include":["mail"],"exclude":["pay"]}]}}}
            """).getAsJsonObject());
        check(doc.accent==0xff2855d9,"accent");
        check(doc.pageMs==0 && doc.openMs==800,"motion bounds");
        check(doc.blocks("unknown").getFirst().columns()==4,"columns bounds");
        var block=doc.blocks("overview").getFirst();
        check(block.matches("mail") && !block.matches("pay") && !block.matches("friends"),"action filtering");
        check(Motion.progress(0,100_000_000,200)==0.5,"progress");
        check(Motion.progress(0,0,0)==1,"disabled motion");
        check(Motion.ease(0)==0 && Motion.ease(1)==1,"easing endpoints");
        double split=Motion.approach(Motion.approach(0,100,8,100),100,8,100);
        check(Math.abs(split-Motion.approach(0,100,16,100))<1e-8,"frame rate independence");
        if(args.length>0) {
            UiDocument server=new UiDocument(JsonParser.parseString(Files.readString(Path.of(args[0]))).getAsJsonObject());
            check(server.hudEnabled && server.hudKind("region") && server.hudMax==3,"HUD config");
            check(server.icon("app:navigation-app").equals("minecraft:compass"),"native item icon");
            check(server.blocks("home-screen").stream().anyMatch(b->b.type().equals("actions") && b.style().equals("launcher")),"server document");
        }
        System.out.println("ECOS document / motion smoke checks passed");
    }
    private static void check(boolean ok,String name) {
        if(!ok) throw new AssertionError(name);
    }
}
