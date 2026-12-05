package com.etherstories.ecosui.client;

import com.etherstories.ecosui.EcosUi;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import java.util.ArrayDeque;
import java.util.Iterator;
import static com.etherstories.ecosui.client.UiDocument.*;

/** Game HUD, independent of the terminal screen. Receives only server-confirmed state. */
@EventBusSubscriber(modid=EcosUi.MODID,value=Dist.CLIENT)
public final class EcosHud {
    private record Notice(String kind,String title,String body,boolean online,long start,int duration) {}
    private static final ArrayDeque<Notice> queue=new ArrayDeque<>();
    private static final SystemToast.SystemToastId FRIEND=new SystemToast.SystemToastId(3600);
    private static final SystemToast.SystemToastId MAIL=new SystemToast.SystemToastId(3600);
    private static final SystemToast.SystemToastId ADMIN=new SystemToast.SystemToastId(5000);
    private static final SystemToast.SystemToastId SYNC=new SystemToast.SystemToastId(3000);
    private static UiDocument doc=new UiDocument(UiCache.definition());
    private static String region="",world="";
    private static int unread=-1,ping=-1,received=0,total=0;
    private static long syncStart,syncComplete;
    private static boolean stateKnown;
    private static double syncDisplayed;
    private static long lastFrame;
    private EcosHud() {}

    static void reload() {
        doc=new UiDocument(UiCache.definition());
        if(!doc.hudEnabled) clear();
        else queue.removeIf(n->!doc.hudKind(n.kind));
    }
    static void clear() {
        queue.clear(); region=world=""; unread=ping=-1; stateKnown=false;
        var toasts=Minecraft.getInstance().getToasts();
        SystemToast.forceHide(toasts,FRIEND);SystemToast.forceHide(toasts,MAIL);SystemToast.forceHide(toasts,SYNC);SystemToast.forceHide(toasts,ADMIN);
        received=total=0; syncStart=syncComplete=lastFrame=0; syncDisplayed=0;
    }
    static String region() { return region; }
    static int unread() { return unread; }
    static int ping() { return ping; }
    static void state(JsonObject o) {
        String next=string(o,"region",""), nextWorld=string(o,"world","");
        int nextUnread=integer(o,"unread",0,0,1000000);
        boolean changed=flag(o,"regionChanged",false), newMail=flag(o,"newMail",false);
        if(doc.hudKind("region") && (changed || (!stateKnown && !next.isBlank()))) {
            notice("region",doc.hudLabel("region","地区"),next.isBlank()?doc.hudLabel("outside","未划分地区"):next,true);
        }
        if(doc.hudKind("mail") && newMail)
            notice("mail",doc.hudLabel("mail","新邮件"),nextUnread+" 封未读",true);
        region=next;world=nextWorld;unread=nextUnread;
        ping=integer(o,"ping",-1,-1,60000); stateKnown=true;
    }
    static void event(JsonObject o) {
        if("admin".equals(string(o,"kind",""))){
            if(doc.hudEnabled)SystemToast.add(Minecraft.getInstance().getToasts(),ADMIN,
                    Component.literal(string(o,"title","保险")),Component.literal(string(o,"body","")));
            return;
        }
        if(!"friend".equals(string(o,"kind",""))) return;
        boolean online=flag(o,"online",true);
        notice("friends",doc.hudLabel(online?"friendOnline":"friendOffline",online?"好友上线":"好友离线"),
                string(o,"body",""),online);
    }
    private static void notice(String kind,String title,String body,boolean online) {
        if(!doc.hudKind(kind) || body.isBlank()) return;
        if(!kind.equals("region")){
            SystemToast.add(Minecraft.getInstance().getToasts(),kind.equals("mail")?MAIL:FRIEND,
                    Component.literal(title),Component.literal(body));
            return;
        }
        long now=System.nanoTime();
        queue.removeIf(n->n.start+n.duration*1_000_000L<=now || (kind.equals("region") && n.kind.equals(kind))
                || (kind.equals("mail") && n.kind.equals(kind)) || (kind.equals("friends") && n.kind.equals(kind) && n.body.equals(body)));
        while(queue.size()>=doc.hudMax) queue.removeFirst();
        queue.addLast(new Notice(kind,title,body,online,now,kind.equals("region")?doc.regionDuration:doc.hudDuration));
    }
    static void syncBegin(int count) {
        received=0;total=count;syncStart=System.nanoTime();syncComplete=0;syncDisplayed=0;
        syncToast(false);
    }
    static void syncChunk(int count) {received=Math.min(count,total);syncToast(false);}
    static void syncDone() {
        if(total>0) {received=total;syncComplete=System.nanoTime();syncToast(true);}
    }
    static void syncAbort() {received=total=0;syncStart=syncComplete=0;syncDisplayed=0;SystemToast.forceHide(Minecraft.getInstance().getToasts(),SYNC);}
    private static void syncToast(boolean complete){
        if(!doc.hudKind("sync")||total<=0)return;
        int percent=complete?100:Math.min(99,100*received/total);
        SystemToast.addOrUpdate(Minecraft.getInstance().getToasts(),SYNC,
                Component.literal(complete?doc.hudLabel("synced","界面定义已同步"):doc.hudLabel("sync","数据同步")),
                Component.literal(percent+"%"));
    }
    @SubscribeEvent public static void renderGame(RenderGuiEvent.Post event) {
        Minecraft mc=Minecraft.getInstance();
        if(mc.player==null || mc.options.hideGui || mc.screen!=null || !UiClient.active()) return;
        render(event.getGuiGraphics(),mc.font,mc.getWindow().getGuiScaledWidth(),mc.getWindow().getGuiScaledHeight(),false);
    }
    static void render(GuiGraphics g,Font font,int width,int height,boolean terminal) {
        if(!UiClient.active() || !doc.hudEnabled || width<90 || height<50) return;
        long now=System.nanoTime();
        double dt=Math.min(100,Math.max(0,(now-lastFrame)/1_000_000.0));lastFrame=now;
        queue.removeIf(n->n.start+n.duration*1_000_000L<=now);
        int margin=doc.hudMargin;
        if(doc.hudKind("sync")&&total>0&&syncStart>0&&(syncComplete==0||now-syncComplete<1_200_000_000L)){
            int bw=Math.min(190,width-2*margin),bx=width-margin-bw,by=margin+34;
            boolean done=syncComplete>0;
            double fraction=done?1:Math.min(.99,received/(double)total);
            panel(g,bx,by,bw,27,doc.accent);
            String label=(done?"数据已更新":received>=total?"校验界面定义":"正在更新数据")+" "+(int)(fraction*100)+"%";
            g.drawString(font,fit(font,label,bw-12),bx+6,by+5,doc.ink,false);
            g.fill(bx+6,by+19,bx+bw-6,by+22,doc.line);
            g.fill(bx+6,by+19,bx+6+(int)((bw-12)*fraction),by+22,doc.accent);
        }
        int y=terminal?Math.max(margin,height-margin-38):margin;
        Iterator<Notice> it=queue.descendingIterator();
        while(it.hasNext()) {
            Notice n=it.next();
            if(y<margin || y+32>height-margin) break;
            double age=(now-n.start)/1_000_000.0;
            double enter=Motion.ease(doc.hudMotion==0?1:age/doc.hudMotion);
            double leave=Motion.ease(doc.hudMotion==0?0:Math.max(0,age-(n.duration-doc.hudMotion))/doc.hudMotion);
            int w=Math.min(Math.max(122,Math.max(font.width(n.title),font.width(n.body))+40),Math.min(208,width-2*margin));
            if(w<65) continue;
            int x=margin-(int)Math.round((1-enter+leave)*(w+margin));
            int color=n.kind.equals("friends")&&!n.online?doc.muted:doc.accent;
            panel(g,x,y,w,32,color);
            ItemStack icon=switch(n.kind) {
                case "region" -> new ItemStack(Items.COMPASS);
                case "mail" -> new ItemStack(Items.WRITABLE_BOOK);
                default -> new ItemStack(Items.PLAYER_HEAD);
            };
            g.renderFakeItem(icon,x+7,y+7);
            g.drawString(font,fit(font,n.title,w-35),x+29,y+5,color,false);
            g.drawString(font,fit(font,n.body,w-35),x+29,y+17,doc.ink,false);
            int remaining=(int)Math.round((w-4)*Motion.clamp(1-age/n.duration));
            if(remaining>0)g.fill(x+2,y+30,x+2+remaining,y+31,color);
            y+=terminal?-37:37;
        }
    }
    private static void panel(GuiGraphics g,int x,int y,int w,int h,int accent) {
        g.fill(x+2,y+2,x+w+2,y+h+2,0x40000000);
        g.fill(x,y,x+w,y+h,doc.surface);
        g.fill(x,y,x+w,y+1,doc.line);
        g.fill(x,y,x+2,y+h,accent);
        g.fill(x,y+h-1,x+w,y+h,doc.line);
    }
    static void segments(GuiGraphics g,int x,int y,int w,int h,double progress,int fill,int track) {
        if(w<1 || h<1)return;
        int count=Math.max(1,Math.min(20,w/4));
        for(int i=0;i<count;i++) {
            int l=x+i*w/count,r=x+(i+1)*w/count-1;
            if(r<=l)r=l+1;
            g.fill(l,y,r,y+h,track);
            double amount=Motion.clamp(progress*count-i);
            int active=(int)Math.round((r-l)*amount);
            if(active>0)g.fill(l,y,l+active,y+h,fill);
        }
    }
    private static String fit(Font f,String text,int width) {
        if(width<=0)return "";
        return f.width(text)<=width?text:f.plainSubstrByWidth(text,Math.max(0,width-f.width("…")))+"…";
    }
}
