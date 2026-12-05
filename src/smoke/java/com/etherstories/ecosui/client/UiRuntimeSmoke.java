package com.etherstories.ecosui.client;

import com.google.gson.JsonParser;
import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;

/** Runs without a game instance; checks the document and motion contract. */
public final class UiRuntimeSmoke {
    public static void main(String[] args) throws Exception {
        var applied=java.time.LocalDate.of(2026,12,5);
        var later=applied.plusDays(1);
        check(DefinitionRevision.format("1025",later,applied).equals("061226.1025.0512"),"local application date");
        check(DefinitionRevision.appliedDate("a","1024",applied,"a","1024",later).equals(applied),"unchanged revision retains date");
        check(DefinitionRevision.appliedDate("a","1024",applied,"a","1025",later).equals(later),"new revision receives local date");
        check(DefinitionRevision.appliedDate("a","1024",applied,"b","1024",later).equals(later),"changed definition receives local date");
        check(DefinitionRevision.format("",applied,applied).equals("—")&&DefinitionRevision.format("invalid",applied,applied).equals("—"),"unknown definition revision");
        check(DefinitionRevision.format("1025",later,null).equals("061226.1025.----"),"missing publication date");
        check(DefinitionRevision.parseDate("2026-02-30")==null,"invalid publication date");
        check(DefinitionRevision.format("1026",java.time.LocalDate.of(2027,1,2),java.time.LocalDate.of(2026,12,31)).equals("020127.1026.3112"),"cross-year revision");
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
        check(Motion.window(0,true).frame()==0 && Motion.window(0,true).content()==0,"opening start");
        check(Motion.window(.12,true).line()>0 && Motion.window(.12,true).frame()==0,"datum line");
        check(Motion.window(.3,true).frame()>0 && Motion.window(.3,true).content()==0,"frame before content");
        check(Motion.window(1,true).content()==1 && Motion.window(1,true).frame()==1,"opening end");
        for(int i=0;i<100;i++) {
            var a=Motion.window(i/100.0,true); var b=Motion.window((i+1)/100.0,true);
            check(a.frame()<=b.frame() && a.content()<=b.content() && a.line()<=b.line(),"monotonic window timeline");
        }
        check(fallback.sequenceOpen && fallback.openMs==340,"opening defaults");
        double split=Motion.approach(Motion.approach(0,100,8,100),100,8,100);
        check(Math.abs(split-Motion.approach(0,100,16,100))<1e-8,"frame rate independence");
        if(args.length>0) {
            UiDocument server=new UiDocument(JsonParser.parseString(Files.readString(Path.of(args[0]))).getAsJsonObject());
            check(server.navigation.equals("bookmarks") && server.bookmarkPull==9 && server.profileFields.contains("mcmmo"),"workspace config");
            check(server.etharia && server.musicEnabled && server.musicHome,"Etharia music style");
            check(server.blocks("music").stream().anyMatch(b->b.type().equals("music")),"music page");
            check(server.blocks("home-screen").stream().anyMatch(b->b.type().equals("music")),"home music block");
            check(server.blocks("admin-region").stream().anyMatch(b->b.type().equals("district")),"district document");
            check(server.tickerEnabled && server.blocks("checkin").stream().anyMatch(b->b.type().equals("calendar")) && server.blocks("insurance").stream().anyMatch(b->b.type().equals("insurance")) && server.blocks("aura").stream().anyMatch(b->b.type().equals("aura")),"workspace blocks");
            check(server.hudEnabled && server.hudKind("region") && server.hudMax==3,"HUD config");
            check(server.icon("app:navigation-app").equals("minecraft:compass"),"native item icon");
            check(server.blocks("home-screen").stream().anyMatch(b->b.type().equals("workspace")),"server document");
        }
        System.out.println("ECOS document / motion smoke checks passed");
    }
    private static void check(boolean ok,String name) {
        if(!ok) throw new AssertionError(name);
    }
}
