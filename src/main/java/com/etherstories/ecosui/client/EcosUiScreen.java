package com.etherstories.ecosui.client;

import com.google.gson.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import java.util.*;
import static com.etherstories.ecosui.client.UiDocument.*;

/** Server-defined document renderer. All action IDs and values come from SCREEN. */
public final class EcosUiScreen extends Screen {
    private JsonObject model;
    private UiDocument doc;
    private List<UiDocument.Block> blocks;
    private final List<Zone> zones = new ArrayList<>();
    private final Map<String,Double> hover = new HashMap<>();
    private final Map<String,ItemStack> icons = new HashMap<>();
    private final Map<String,Double> bookmarkOffsets = new HashMap<>();
    private boolean bookmarks;
    private String previousBookmarkRoot="";
    private double avatarYaw,avatarPitch;
    private long opened, lastFrame, pageChanged, closing;
    private double closeFrom=1;
    private boolean inputReady;
    private double scroll, targetScroll, navScroll, navTarget, dt;
    private int maxScroll, navMax, contentX, contentY, contentW, contentH, navX, navY, navW, navH;
    private String pageId;
    private int pageDirection=1;
    private final Map<String,Double> scrollMemory = new HashMap<>();
    private String focused="";
    private boolean keyboard=false;
    private EditBox search;
    private boolean searchVisible, searchBusy, idMode;
    private String searchMessage="",historyMessage="";
    private boolean serverHistory;
    private boolean localHistory(){return pageId.equals("music-history")&&!serverHistory;}
    private long searchSent;
    private String selectedAura="";
    private int auraPage;
    private double tickerOffset;
    private String tickerText="";
    private Component previewTooltip;
    private JsonArray liveTicker=new JsonArray();
    void ticker(JsonArray values){liveTicker=values;}

    private boolean menuSearch(){return flag(model,"menuSearch",false);}
    private String formAction(){return string(model,"formAction","");}
    void searchStatus(String message,boolean busy){if(pageId.equals("music-history")){historyMessage=message;return;}if(!menuSearch())return;searchMessage=message;searchBusy=busy;if(!busy)searchSent=0;}
    private void submitSearch(){
        if(search==null||searchBusy)return;
        String query=search.getValue().trim();
        if(query.isBlank())return;
        if(!formAction().isBlank()){
            UiClient.sendAction(formAction(),query);
            search.setFocused(false);
            return;
        }
        searchBusy=true;searchSent=System.nanoTime();searchMessage=idMode?"提交中":"搜索中";
        UiClient.sendAction(idMode?"music.id":pageId.equals("music-search")?"ms.retry":"music.search",query);
    }

    public EcosUiScreen(JsonObject model) {
        super(Component.literal("ECOS"));
        this.model=model;this.liveTicker=array(model,"ticker");
        this.pageId=string(model,"page","");
        reloadDefinition();
        UiClient.requestUpdateIfAvailable();
    }
    public void update(JsonObject next) {
        if(next==null || closing!=0) return;
        String page=string(next,"page","");
        if(!page.equals(pageId)) {
            int before=array(model,"trail").size(), after=array(next,"trail").size();
            boolean returning=after<before && string(next,"root","").equals(string(model,"root",""));
            pageDirection=returning?-1:after>before?1:tabIndex(next,page)>=tabIndex(model,pageId)?1:-1;
            if(scrollMemory.size()>64) scrollMemory.clear();
            scrollMemory.put(pageId,targetScroll);
            pageId=page; blocks=doc.blocks(page);serverHistory=false;historyMessage="";
            selectedAura="";auraPage=0;
            dragVertex=-1;mapVisible=false;mapManual=false;mapPanning=false;mapWorld="";districtTerrain.close();
            if(search!=null)search.setFocused(false);search=null;searchVisible=false;searchBusy=false;searchMessage="";idMode=false; pageChanged=System.nanoTime();
            scroll=targetScroll=returning?scrollMemory.getOrDefault(page,0.0):0; hover.clear(); focused="";
        }
        if(search!=null&&!string(next,"formValue","").equals(string(model,"formValue",""))&&next.has("formValue"))
            search.setValue(string(next,"formValue",""));
        model=next;liveTicker=array(next,"ticker"); zones.clear();
        if(hover.size()>512) hover.clear();
    }
    public void reloadDefinition() { doc=new UiDocument(UiCache.definition()); blocks=doc.blocks(pageId); hover.clear(); icons.clear(); bookmarkOffsets.clear(); }
    private int tabIndex(JsonObject data,String id) {
        int i=0;
        for(JsonElement e:array(data,"tabs")) {
            if(e.isJsonObject() && id.equals(string(e.getAsJsonObject(),"id",""))) return i;
            i++;
        }
        return i;
    }
    @Override public void render(GuiGraphics g,int mx,int my,float partial) {
        try { previewTooltip=null;renderDocument(g,mx,my,partial); EcosHud.render(g,font,width,height,true); if(previewTooltip!=null)g.renderTooltip(font,previewTooltip,mx,my); }
        catch(RuntimeException ex) { UiClient.reportFailure(ex); }
    }
    private void renderDocument(GuiGraphics g,int mx,int my,float partial) {
        long now=System.nanoTime();
        if(opened==0) { opened=now; lastFrame=now; pageChanged=now; }
        dt=Math.min(100,Math.max(0,(now-lastFrame)/1_000_000.0)); lastFrame=now;
        double progress=Motion.progress(opened,now,doc.openMs);
        double exit=closing==0?0:Motion.progress(closing,now,doc.closeMs);
        if(exit>=1) { finishClose(); return; }
        double timeline=closing==0?progress:closeFrom*(1-exit);
        Motion.WindowFrame animation=Motion.window(timeline,doc.sequenceOpen);
        inputReady=closing==0 && progress>=1;
        double show=animation.backdrop();
        zones.clear();searchVisible=false;mapVisible=false;
        if(searchBusy && searchSent>0 && now-searchSent>20_000_000_000L){searchBusy=false;searchMessage="请求超时";}
        if(width<20 || height<20) return;
        g.fill(0,0,width,height,((int)(show*132)<<24)|(doc.backdrop&0xffffff));
        int w=Math.min(doc.maxWidth,Math.max(1,width-24));
        int h=Math.min(doc.maxHeight,Math.max(1,height-24));
        int x=(width-w)/2, y=(height-h)/2;
        int right=x+w,bottom=y+h;
        // A cobalt datum line establishes the window, then the frame unfolds around it.
        int centerY=y+h/2;
        int lineW=(int)Math.round(w*animation.line());
        if(animation.frame()<.02) {
            if(lineW>0)g.fill(x+(w-lineW)/2,centerY,x+(w+lineW)/2,centerY+2,doc.accent);
            return;
        }
        int reveal=Math.max(2,(int)Math.round(h*animation.frame()));
        int top=centerY-reveal/2, bottomClip=top+reveal;
        g.enableScissor(x,Math.max(0,top),Math.min(width,right+3),Math.min(height,bottomClip+3));
        try {
        bookmarks="bookmarks".equals(doc.navigation) && w>=160;
        int paneX=bookmarks?x+Math.min(doc.railWidth,Math.max(48,w/3)):x;
        g.fill(paneX+2,y+3,right+2,bottom+3,0x33000000);
        g.fill(paneX,y,right,bottom,doc.surface);
        if(doc.etharia) {
            g.fillGradient(paneX,y,right,bottom,doc.surface,Motion.mix(doc.surface,doc.rail,.48));
            int stripe=Math.min(28,right-paneX);
            for(int i=0;i<stripe;i++)g.fill(right-stripe+i,y,right-stripe+i+1,y+Math.min(28,i+1),Motion.mix(doc.surface,doc.accent,.10));
        }
        g.fill(paneX,y,paneX+1,bottom,doc.line);
        g.fill(right-1,y,right,bottom,doc.line);
        g.fill(paneX,y,right,y+2,doc.accent);
        if(animation.frame()<1) {
            g.fill(x,top,right,top+1,doc.accent);
            g.fill(x,bottomClip-1,right,bottomClip,doc.line);
        }
        // The shell and content wipe in from their final coordinates. No font scaling.
        int contentReveal=(int)Math.round(h*animation.content());
        if(contentReveal<=0) return;
        g.enableScissor(x,y,right,Math.min(bottom,y+contentReveal));
        try {
        String clientVersion="ECOS v"+com.etherstories.ecosui.EcosUi.VERSION;
        String revision="DSI "+UiCache.revision();
        int ping=EcosHud.ping();
        String signal=ping<0||w<150?"":ping+" ms";
        int reserved=signal.isEmpty()?42:font.width(signal)+66;
        int footerWidth=Math.max(0,right-paneX-reserved-8);
        boolean splitFooter=font.width(clientVersion+" / "+revision)>footerWidth;
        int titleH=doc.tickerEnabled?47:32, footerH=splitFooter?30:18;
        boolean rail=bookmarks || (w>=360 && !"top".equals(doc.navigation));
        int railW=rail?Math.min(doc.railWidth,Math.max(48,w/3)):w;
        g.fill(paneX,y+2,right,y+32,doc.etharia?doc.ink:doc.rail);
        if(doc.tickerEnabled)drawTicker(g,paneX,y+32,right,now);
        int brandX=paneX+10;
        g.fill(brandX,y+8,brandX+2,y+26,doc.accent);
        g.drawString(font,fit(doc.brand,Math.max(12,(right-paneX)/3)),brandX+7,y+8,doc.etharia?doc.surface:doc.ink,false);
        g.drawString(font,fit(doc.caption,Math.max(0,right-paneX-100)),brandX+7,y+20,doc.etharia?doc.line:doc.muted,false);
        int cw=Math.min(65,Math.max(28,font.width(doc.close)+22));
        int cx=right-cw-4,cy=y+5;
        Zone close=new Zone(cx,cy,cw,23,"$close","","close");
        if(doc.etharia)g.fill(cx,cy,cx+cw,cy+23,Motion.mix(doc.ink,doc.accent,close.contains(mx,my)?.45:.15));
        else drawZone(g,close,mx,my,false);
        g.drawString(font,fit(doc.close,cw-12),cx+6,cy+7,doc.etharia?doc.surface:doc.ink,false);
        zones.add(close);
        int bodyTop=y+titleH,bodyBottom=Math.max(bodyTop,bottom-footerH);
        navX=x; navY=bodyTop; navW=railW; navH=rail?bodyBottom-bodyTop:Math.min(29,bodyBottom-bodyTop);
        contentX=rail?x+railW+doc.gap:x+doc.gap;
        int workspaceTop=rail?bodyTop:bodyTop+navH;
        boolean breadcrumb=model.has("trail") && (!bookmarks || canBack());
        contentY=workspaceTop+doc.gap+(breadcrumb?22:0);
        contentW=Math.max(1,right-contentX-doc.gap);
        contentH=Math.max(0,bodyBottom-contentY-doc.gap/2);
        drawNav(g,mx,my,rail);
        if(breadcrumb && contentH>0) {
            int sy=workspaceTop+4, start=contentX;
            if(canBack()) {
                int bw=Math.min(contentW,Math.max(30,font.width(doc.back)+20));
                Zone back=new Zone(start,sy,bw,20,"nav.back","","shell-back");
                g.fill(start,sy,start+bw,sy+20,doc.rail);
                drawZone(g,back,mx,my,false);
                g.drawString(font,fit("< "+doc.back,bw-8),start+4,sy+6,doc.ink,false);
                zones.add(back); start+=bw+8;
            }
            StringBuilder path=new StringBuilder();
            for(JsonElement e:array(model,"trail")) if(e.isJsonObject()) {
                if(!path.isEmpty()) path.append(" / ");
                path.append(string(e.getAsJsonObject(),"label",""));
            }
            String region=EcosHud.region();
            int pathWidth=contentX+contentW-start;
            if(!region.isBlank() && pathWidth>=180) {
                String area=fit(" / "+region,pathWidth/2);
                int regionX=contentX+contentW-font.width(area);
                g.drawString(font,area,regionX,sy+6,doc.accent,false);
                pathWidth=regionX-start-8;
            }
            g.drawString(font,fit(path.toString(),Math.max(0,pathWidth)),start,sy+6,doc.muted,false);
            g.fill(contentX,sy+22,contentX+contentW,sy+23,doc.line);
        }
        if(contentH>0) {
            int total=layout(null,contentX,contentY,contentW,mx,my,false);
            maxScroll=Math.max(0,total-contentH);
            targetScroll=Math.max(0,Math.min(maxScroll,targetScroll));
            scroll=Math.max(0,Math.min(maxScroll,Motion.approach(scroll,targetScroll,dt,doc.scrollMs)));
            int offset=pageChanged==opened?0:(int)Math.round((1-Motion.ease(Motion.progress(pageChanged,now,doc.pageMs)))*14*pageDirection);
            g.enableScissor(contentX,contentY,contentX+contentW,contentY+contentH);
            try { layout(g,contentX+offset,contentY-(int)Math.round(scroll),contentW,mx,my,true); }
            finally { g.disableScissor(); }
            if(maxScroll>0) {
                int bar=Math.max(8,contentH*contentH/Math.max(1,total));
                int by=contentY+(int)((contentH-bar)*scroll/maxScroll);
                g.fill(right-4,by,right-2,by+bar,doc.accent);
            }
        } else maxScroll=0;
        g.fill(paneX,bottom-footerH,right,bottom,doc.rail);
        g.fill(paneX,bottom-footerH,right,bottom-footerH+1,doc.line);
        if(splitFooter){
            g.drawString(font,fit(revision,Math.max(0,right-paneX-16)),paneX+8,bottom-24,doc.muted,false);
            g.drawString(font,fit(clientVersion,footerWidth),paneX+8,bottom-12,doc.muted,false);
        }else{
            g.drawString(font,clientVersion+" / "+revision,paneX+8,bottom-12,doc.muted,false);
        }
        if(inputReady&&inside(mx,my,paneX+4,bottom-footerH,Math.max(0,right-paneX-8),footerH))
            previewTooltip=Component.literal(clientVersion+" / "+revision+" · 定义同步标识");
        if(!signal.isEmpty() && w>=150) {
            int sx=right-46-font.width(signal)-15;
            int bars=ping<50?4:ping<120?3:ping<250?2:1;
            for(int i=0;i<4;i++)g.fill(sx+i*3,bottom-4-(i+1)*2,sx+i*3+2,bottom-4,i<bars?doc.accent:doc.line);
            g.drawString(font,signal,sx+15,bottom-12,doc.muted,false);
        }
        g.drawString(font,"ESC",right-34,bottom-12,doc.muted,false);
        if(doc.cornerMark) for(int i=0;i<10;i++)g.fill(right-10+i,bottom-1-i,right,bottom-i,doc.accent);
        super.render(g,mx,my,partial);
        drawUpdateBubble(g,right,bottom,footerH);
        } finally { g.disableScissor(); }
        } finally { g.disableScissor(); if(!inputReady) zones.clear(); }
    }
    /** ECOS 风格右下角气泡：客户端模组下载进度 / 重启提示。 */
    private void drawUpdateBubble(GuiGraphics g,int right,int bottom,int footerH) {
        UiClient.UpdateStatus status=UiClient.updateStatus();
        if(status.state()==UiClient.UpdateState.NONE||status.state()==UiClient.UpdateState.AVAILABLE)return;
        int bw=Math.min(238,Math.max(120,contentW-12));
        int bh=status.state()==UiClient.UpdateState.DOWNLOADING?52:44;
        int bx=right-bw-8, by=bottom-footerH-bh-8;
        if(bx<contentX-8||by<contentY)return;
        String title,body; int bodyColor=doc.muted;
        String version=status.version()==null?"":status.version();
        switch(status.state()) {
            case DOWNLOADING -> {
                title="ECOS UI 更新";
                body="正在下载 "+version+"  "+Math.round(status.progress()*100)+"%";
            }
            case DONE -> {
                title="ECOS UI "+version+" 已就绪";
                body="重启客户端应用最新版本";
                bodyColor=doc.accent;
            }
            default -> {
                title="ECOS UI 更新失败";
                body="请重新进入服务器后重试";
            }
        }
        g.fill(bx+2,by+3,bx+bw+2,by+bh+3,0x44000000);
        g.fill(bx,by,bx+bw,by+bh,doc.rail);
        g.fill(bx,by,bx+2,by+bh,doc.accent);
        g.fill(bx,by,bx+bw,by+1,doc.line);
        g.fill(bx,by+bh-1,bx+bw,by+bh,doc.line);
        g.fill(bx+bw-1,by,bx+bw,by+bh,doc.line);
        g.drawString(font,fit(title,bw-14),bx+9,by+6,doc.ink,false);
        g.drawString(font,fit(body,bw-14),bx+9,by+20,bodyColor,false);
        if(status.state()==UiClient.UpdateState.DOWNLOADING) {
            int tx=bx+9,ty=by+bh-10,tw=Math.max(1,bw-18);
            g.fill(tx,ty,tx+tw,ty+3,doc.line);
            int fill=(int)Math.round(tw*status.progress());
            if(fill>0)g.fill(tx,ty,tx+fill,ty+3,doc.accent);
        }
    }

    private void drawNav(GuiGraphics g,int mx,int my,boolean rail) {
        if(navW<=0 || navH<=0) return;
        if(bookmarks) { drawBookmarks(g,mx,my); return; }
        g.fill(navX,navY,navX+navW,navY+navH,doc.rail);
        JsonArray tabs=array(model,"tabs");
        int total=0;
        for(JsonElement e:tabs) if(e.isJsonObject()) total+=rail?28:Math.max(58,font.width(navLabel(e.getAsJsonObject()))+22+(doc.tabCode(string(e.getAsJsonObject(),"id",""),0).isBlank()?0:22));
        navMax=Math.max(0,total-(rail?navH:navW));
        navTarget=Math.max(0,Math.min(navMax,navTarget));
        navScroll=Math.max(0,Math.min(navMax,Motion.approach(navScroll,navTarget,dt,doc.scrollMs)));
        int cursor=-(int)Math.round(navScroll),index=0;
        g.enableScissor(navX,navY,navX+navW,navY+navH);
        try {
            for(JsonElement e:tabs) {
                if(!e.isJsonObject()) continue;
                JsonObject t=e.getAsJsonObject();
                String id=string(t,"id",""), label=navLabel(t);
                String code=fit(doc.tabCode(id,index),24);
                int inset=code.isBlank()?10:30;
                int extent=rail?28:Math.max(58,font.width(label)+inset+12);
                Zone z=new Zone(navX+(rail?0:cursor),navY+(rail?cursor:0),rail?navW:extent,rail?extent:navH,"tab:"+id,"","tab:"+id);
                boolean active=id.equals(string(model,"root",pageId));
                if(z.intersects(navX,navY,navW,navH)) {
                    drawZone(g,z,mx,my,active);
                    if(active) g.fill(z.x,z.y,z.x+(rail?3:z.w),z.y+(rail?z.h:2),doc.accent);
                    if(!code.isBlank()) g.drawString(font,code,z.x+8,z.y+9,active?doc.accent:doc.muted,false);
                    g.drawString(font,fit(label,z.w-inset-5),z.x+inset,z.y+9,active?doc.accent:doc.ink,false);
                    addClipped(z,navX,navY,navW,navH);
                }
                cursor+=extent; index++;
            }
        } finally { g.disableScissor(); }
    }
    private void drawBookmarks(GuiGraphics g,int mx,int my) {
        JsonArray tabs=array(model,"tabs");
        int step=24, tabH=21, pull=Math.min(doc.bookmarkPull,Math.max(0,navW/4));
        navMax=Math.max(0,tabs.size()*step-navH);
        String root=string(model,"root",pageId);
        if(!root.equals(previousBookmarkRoot)) {
            int index=tabIndex(model,root);
            if(index*step<navTarget) navTarget=index*step;
            else if((index+1)*step>navTarget+navH)navTarget=(index+1)*step-navH;
            previousBookmarkRoot=root;
        }
        navTarget=Math.max(0,Math.min(navMax,navTarget));
        navScroll=Motion.approach(navScroll,navTarget,dt,doc.scrollMs);
        int y=navY-(int)Math.round(navScroll),edge=navX+navW;
        g.enableScissor(navX,navY,edge,navY+navH);
        try {
            for(JsonElement e:tabs) {
                if(!e.isJsonObject())continue;
                JsonObject t=e.getAsJsonObject();
                String id=string(t,"id",""),label=navLabel(t);
                boolean active=id.equals(root);
                double shift=Motion.approach(bookmarkOffsets.getOrDefault(id,0.0),active?1:0,dt,doc.bookmarkMs);
                bookmarkOffsets.put(id,shift);
                int left=navX+pull-(int)Math.round(pull*shift);
                Zone z=new Zone(left,y,edge-left,tabH,"tab:"+id,"","tab:"+id);
                if(z.intersects(navX,navY,navW,navH)) {
                    int bg=doc.etharia?(active?doc.accent:doc.ink):(active?doc.surface:doc.rail);
                    boolean over=inputReady && z.contains(mx,my) && inside(mx,my,navX,navY,navW,navH);
                    double hoverT=Motion.approach(hover.getOrDefault(z.key,0.0),over?1:0,dt,doc.hoverMs);
                    hover.put(z.key,hoverT);
                    g.fill(left+1,y+1,edge,y+tabH+1,0x33000000);
                    g.fill(left,y+2,edge,y+tabH-2,Motion.mix(bg,doc.etharia?doc.accent:doc.hover,hoverT*.75));
                    g.fill(left+2,y,edge,y+2,bg);
                    g.fill(left+2,y+tabH-2,edge,y+tabH,bg);
                    g.fill(left+2,y,edge,y+1,doc.line);
                    g.fill(left+2,y+tabH-1,edge,y+tabH,doc.line);
                    g.fill(left,y+3,left+2,y+tabH-3,active?doc.accent:doc.line);
                    g.drawString(font,fit(label,edge-left-12),left+7,y+7,doc.etharia?doc.surface:active?doc.accent:doc.ink,false);
                    if(keyboard && focused.equals(z.key))g.fill(left+3,y+tabH-2,edge-2,y+tabH-1,doc.accent);
                    addClipped(z,navX,navY,navW,navH);
                }
                y+=step;
            }
        } finally { g.disableScissor(); }
    }

    private int workspace(GuiGraphics g,int x,int y,int w,int mx,int my,boolean draw) {
        JsonObject profile=object(model,"profile");
        List<JsonObject> rows=new ArrayList<>();
        for(JsonElement e:array(profile,"fields")) if(e.isJsonObject()) rows.add(e.getAsJsonObject());
        if(!doc.profileFields.isEmpty()) {
            List<JsonObject> ordered=new ArrayList<>();
            for(String id:doc.profileFields) for(JsonObject row:rows)
                if(id.equals(string(row,"id",""))) ordered.add(row);
            rows=ordered;
        }
        boolean sideBySide=w>=180;
        int modelW=sideBySide?Math.min(doc.modelWidth,w*2/5):w;
        int modelH=doc.modelHeight;
        int infoX=sideBySide?x+modelW+12:x;
        int infoW=Math.max(1,x+w-infoX);
        int infoY=sideBySide?y:y+modelH+12;
        int hour=java.time.LocalTime.now().getHour();
        String greet=hour<5?"晚上好":hour<11?"上午好":hour<14?"中午好":hour<18?"下午好":"晚上好";
        String greeting=greet+"，"+string(profile,"name",string(model,"subtitle",""));
        boolean twoLine=font.width(greeting)>infoW;
        int rowY=infoY+(twoLine?36:25)+(string(profile,"signature","").isBlank()?0:11);
        String name=string(profile,"name",string(model,"subtitle",""));
        String signature=string(profile,"signature","");
        if(draw) {
            g.fillGradient(x,y,x+modelW,y+modelH,doc.rail,doc.surface);
            if(doc.etharia){
                int band=Math.min(modelW,modelH/2);
                for(int i=0;i<band;i++)g.fill(x+i,y+modelH-band+i,x+i+1,y+modelH,Motion.mix(doc.rail,doc.accent,.17));
                g.drawString(font,fit("ETHARIA",modelW-10),x+5,y+8,doc.muted,false);
            }
            g.fill(x,y,x+modelW,y+1,doc.line);
            g.fill(x,y+modelH-1,x+modelW,y+modelH,doc.line);
            g.fill(x+5,y+5,x+17,y+6,doc.accent);
            var player=Minecraft.getInstance().player;
            if(player!=null && modelW>=30 && y+modelH>contentY && y<contentY+contentH) {
                int l=x+5,t=y+18,r=x+modelW-5,b=y+modelH-12;
                int scale=Math.max(8,Math.min((b-t)*4/9,(r-l)*2/3));
                double targetYaw=doc.followMouse?Math.max(-.45,Math.min(.45,((l+r)/2.0-mx)/100)):0;
                double targetPitch=doc.followMouse?Math.max(-.25,Math.min(.25,((t+b)/2.0-my)/140)):0;
                avatarYaw=Motion.approach(avatarYaw,targetYaw,dt,160);
                avatarPitch=Motion.approach(avatarPitch,targetPitch,dt,160);
                InventoryScreen.renderEntityInInventoryFollowsAngle(g,l,t,r,b,scale,0.0625f,(float)avatarYaw,(float)avatarPitch,player);
            }


            g.pose().pushPose();
            try {
                float scale=font.width(greeting)*1.5<=infoW?1.5f:1f;
                g.pose().translate(infoX,infoY+5,0);g.pose().scale(scale,scale,1);
                if(twoLine){
                    g.drawString(font,fit(greet+"，",infoW),0,0,doc.ink,false);
                    g.drawString(font,fit(name,infoW),0,13,doc.ink,false);
                }else g.drawString(font,fit(greeting,(int)(infoW/scale)),0,0,doc.ink,false);
            } finally {g.pose().popPose();}
            if(!signature.isBlank())g.drawString(font,fit(signature,infoW),infoX,infoY+(twoLine?32:21),doc.muted,false);
        }
        for(JsonObject row:rows) {
            String id=string(row,"id",""),label=string(row,"label",""),value=string(row,"value","");
            if("mail".equals(id)&&EcosHud.unread()>=0)value=Integer.toString(EcosHud.unread());
            if("ping".equals(id)&&EcosHud.ping()>=0)value=EcosHud.ping()+" ms";
            if("region".equals(id)&&!EcosHud.region().isBlank())value=EcosHud.region();
            if(draw) {
                g.fill(infoX,rowY,infoX+infoW,rowY+1,doc.line);
                int labelWidth=Math.min(infoW/2,font.width(label)+8);
                g.drawString(font,fit(label,labelWidth),infoX,rowY+5,doc.muted,false);
                String v=fit(value,Math.max(0,infoW-labelWidth-5));
                g.drawString(font,v,infoX+infoW-font.width(v),rowY+5,doc.ink,false);
            }
            rowY+=15;
        }
        return Math.max(y+modelH,rowY)-y+8;
    }

    private int music(GuiGraphics g,int x,int y,int w,boolean compact,boolean draw) {
        if(!doc.musicEnabled || compact&&!doc.musicHome)return 0;
        boolean playing=EcosMusic.playing();
        int cover=compact?38:Math.min(doc.coverSize,Math.max(40,w/3));
        int h=compact?56:Math.max(cover+20,120);
        if(w<110)cover=0;
        int tx=x+(cover>0?cover+13:7),tw=Math.max(1,x+w-tx-6);
        if(draw){
            g.fill(x,y,x+w,y+h,doc.etharia?doc.ink:doc.rail);
            int ink=doc.etharia?doc.surface:doc.ink, muted=doc.etharia?doc.line:doc.muted;
            g.fill(x,y,x+w,y+1,doc.accent);
            if(cover>0){
                int cx=x+5,cy=y+6;
                g.fill(cx,cy,cx+cover,cy+cover,doc.rail);
                if(!EcosMusic.cover(g,cx,cy,cover)){
                    g.renderFakeItem(new ItemStack(net.minecraft.world.item.Items.MUSIC_DISC_CAT),cx+(cover-16)/2,cy+(cover-16)/2);
                }
            }
            String status=!EcosMusic.available()?doc.musicLabel("unavailable","AllMusic 未连接"):
                    EcosMusic.muted()?doc.musicLabel("muted","已关闭听歌"):
                    playing?doc.musicLabel("playing","正在播放"):doc.musicLabel("idle","暂无播放");
            g.drawString(font,fit("ALLMUSIC / "+status,tw),tx,y+6,muted,false);
            if(playing){
                g.drawString(font,fit(EcosMusic.value("name"),tw),tx,y+19,ink,false);
                if(compact){
                    String line=EcosMusic.lyric(false);
                    if(line.isBlank() || EcosMusic.muted())line=EcosMusic.value("artist");
                    g.drawString(font,fit(line.replace('\n',' '),tw),tx,y+31,muted,false);
                }else{
                    g.drawString(font,fit(EcosMusic.value("artist")+" / "+EcosMusic.value("album"),tw),tx,y+32,muted,false);
                    String previous=EcosMusic.value("previous"),lyric=EcosMusic.lyric(false),translation=EcosMusic.lyric(true),next=EcosMusic.value("next");
                    g.drawString(font,fit(previous.replace('\n',' '),tw),tx,y+46,muted,false);
                    int ly=(int)Math.round(4*(1-EcosMusic.lyricEnter()));
                    g.drawString(font,fit((lyric.isBlank()?doc.musicLabel("noLyric","暂无歌词"):lyric).replace('\n',' '),tw),tx,y+58+ly,ink,false);
                    if(doc.musicTranslation&&!translation.isBlank())g.drawString(font,fit(translation.replace('\n',' '),tw),tx,y+71,muted,false);
                    else g.drawString(font,fit(next.replace('\n',' '),tw),tx,y+71,muted,false);
                    if(doc.musicTranslation&&!translation.isBlank()&&h>=114)g.drawString(font,fit(next.replace('\n',' '),tw),tx,y+84,muted,false);
                }
                long position=EcosMusic.position(),duration=EcosMusic.duration();
                if(duration>0){
                    double progress=Motion.clamp(position/(double)duration);
                    int barY=y+h-5;
                    g.fill(x+5,barY,x+w-5,barY+2,muted);
                    g.fill(x+5,barY,x+5+(int)((w-10)*progress),barY+2,doc.accent);
                    if(!compact){String time=EcosMusic.time(position)+" / "+EcosMusic.time(duration);
                        g.drawString(font,fit(time,tw),tx,y+h-16,muted,false);}
                }
            }
        }
        return h+8;
    }

    private int mapX,mapY,mapW,mapH,dragVertex=-1;
    private double mapScale,mapCenterX,mapCenterZ;
    private List<DistrictOverlay.Point> mapPoints=List.of();
    private boolean mapVisible,mapPanning,mapManual;
    private String mapWorld="";
    private final DistrictMapTerrain districtTerrain=new DistrictMapTerrain();
    private int districtMap(GuiGraphics g,int x,int y,int w,boolean draw){
        var data=object(model,"district");var points=DistrictOverlay.points(data);
        if(!data.has("world"))return 0;
        int h=Math.max(64,Math.min(148,contentH-18));
        if(w<48)return 0;
        if(!draw)return h+8;
        if(y<contentY||y+h>contentY+contentH)return h+8;
        var player=Minecraft.getInstance().player;
        int playerX=player==null?0:player.getBlockX(),playerZ=player==null?0:player.getBlockZ();
        int minX=points.stream().mapToInt(DistrictOverlay.Point::x).min().orElse(playerX),maxX=points.stream().mapToInt(DistrictOverlay.Point::x).max().orElse(playerX);
        int minZ=points.stream().mapToInt(DistrictOverlay.Point::z).min().orElse(playerZ),maxZ=points.stream().mapToInt(DistrictOverlay.Point::z).max().orElse(playerZ);
        String world=string(data,"world","");
        if(!world.equals(mapWorld)){mapWorld=world;mapManual=false;mapPanning=false;dragVertex=-1;}
        if(dragVertex<0){
            if(!mapManual){
                mapCenterX=((double)minX+maxX)/2;mapCenterZ=((double)minZ+maxZ)/2;
                mapScale=Math.min((w-24)/Math.max(96.0,maxX-minX),(h-28)/Math.max(96.0,maxZ-minZ))*.85;
                mapScale=Math.max(.000003,Math.min(8,mapScale));
            }
            mapPoints=points;
        }
        mapX=x;mapY=y;mapW=w;mapH=h;mapVisible=true;
        g.fill(x,y,x+w,y+h,doc.rail);
        double gridStep=16;
        while(gridStep*mapScale<14)gridStep*=2;
        double gridPixels=gridStep*mapScale;
        double firstX=x+w/2.0+(Math.floor((mapCenterX-w/(2*mapScale))/gridStep)*gridStep-mapCenterX)*mapScale;
        double firstY=y+h/2.0+(Math.floor((mapCenterZ-h/(2*mapScale))/gridStep)*gridStep-mapCenterZ)*mapScale;
        for(double i=firstX;i<x+w;i+=gridPixels)if(i>=x)g.fill((int)i,y,(int)i+1,y+h,doc.line);
        for(double i=firstY;i<y+h;i+=gridPixels)if(i>=y)g.fill(x,(int)i,x+w,(int)i+1,doc.line);
        g.enableScissor(x,y,x+w,y+h);
        try{
            String source=districtTerrain.draw(g,x,y,w,h,mapCenterX,mapCenterZ,mapScale,string(data,"dimension",""));
            if(player!=null&&Minecraft.getInstance().level!=null&&Minecraft.getInstance().level.dimension().location().toString().equals(string(data,"dimension",""))){
                int playerPX=px(playerX),playerPZ=pz(playerZ);
                g.fill(playerPX-3,playerPZ-3,playerPX+4,playerPZ+4,0xfff7f8fa);
                g.fill(playerPX-2,playerPZ-2,playerPX+3,playerPZ+3,0xff263143);
            }
            for(int i=0;i<mapPoints.size();i++){
                var a=mapPoints.get(i);
                int ax=px(a.x()),ay=pz(a.z());
                if(i+1<mapPoints.size()||flag(data,"closed",false)){
                    var b=mapPoints.get((i+1)%mapPoints.size());
                    mapLine(g,ax,ay,px(b.x()),pz(b.z()),0xfff7f8fa,3);
                    mapLine(g,ax,ay,px(b.x()),pz(b.z()),doc.accent,1);
                }
                g.fill(ax-2,ay-2,ax+3,ay+3,i==dragVertex?doc.ink:doc.accent);
                g.drawString(font,Integer.toString(i+1),ax+4,ay-10,0xffffffff,true);
            }
            if(data.has("spawn")){
                var spawn=data.getAsJsonArray("spawn");
                int sx=px(spawn.get(0).getAsInt()),sy=pz(spawn.get(1).getAsInt());
                g.fill(sx-4,sy-1,sx+5,sy+2,doc.ink);g.fill(sx-1,sy-4,sx+2,sy+5,doc.ink);
            }
            String coords=source+" / "+Math.round(mapCenterX)+", "+Math.round(mapCenterZ);
            int labelW=Math.min(w-42,font.width(coords)+8);
            g.fill(x+4,y+4,x+4+labelW,y+17,0xd9202c3d);
            if(labelW>8)g.drawString(font,fit(coords,labelW-8),x+8,y+6,0xfff3f5f8,false);
            g.fill(x+w-33,y+4,x+w-4,y+17,0xd9202c3d);
            g.drawString(font,"复位",x+w-29,y+6,0xfff3f5f8,false);
        }finally{g.disableScissor();}
        return h+8;
    }
    private int px(int x){return mapX+mapW/2+(int)Math.round((x-mapCenterX)*mapScale);}
    private int pz(int z){return mapY+mapH/2+(int)Math.round((z-mapCenterZ)*mapScale);}
    private static void mapLine(GuiGraphics g,int x,int y,int xx,int yy,int color,int thickness){
        double len=Math.hypot(xx-x,yy-y);
        if(len<.5)return;
        g.pose().pushPose();
        try{
            g.pose().translate(x,y,0);
            g.pose().mulPose(com.mojang.math.Axis.ZP.rotation((float)Math.atan2(yy-y,xx-x)));
            g.fill(0,-thickness/2,(int)Math.ceil(len),thickness-thickness/2,color);
        }finally{g.pose().popPose();}
    }
    private boolean mapClick(double x,double y){
        if(!mapVisible||!inputReady||!inside(x,y,mapX,mapY,mapW,mapH))return false;
        if(inside(x,y,mapX+mapW-33,mapY+4,29,13)){mapManual=false;return true;}
        for(int i=mapPoints.size()-1;i>=0;i--){
            var p=mapPoints.get(i);
            if(Math.hypot(x-px(p.x()),y-pz(p.z()))<=7){dragVertex=i;mapManual=true;return true;}
        }
        mapPanning=true;mapManual=true;return true;
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(mapPanning&&button==0){
            mapCenterX=Math.max(-30000000,Math.min(30000000,mapCenterX-dx/mapScale));
            mapCenterZ=Math.max(-30000000,Math.min(30000000,mapCenterZ-dy/mapScale));
            return true;
        }
        if(dragVertex>=0&&button==0&&mapVisible){
            x=Math.max(mapX+3,Math.min(mapX+mapW-3,x));y=Math.max(mapY+3,Math.min(mapY+mapH-3,y));
            int wx=(int)Math.round(Math.max(-30000000,Math.min(30000000,mapCenterX+(x-mapX-mapW/2.0)/mapScale))),wz=(int)Math.round(Math.max(-30000000,Math.min(30000000,mapCenterZ+(y-mapY-mapH/2.0)/mapScale)));
            var copy=new ArrayList<>(mapPoints);copy.set(dragVertex,new DistrictOverlay.Point(wx,wz));mapPoints=copy;
            return true;
        }
        return super.mouseDragged(x,y,button,dx,dy);
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        if(mapPanning&&button==0){mapPanning=false;return true;}
        if(dragVertex>=0&&button==0){
            if(dragVertex>=mapPoints.size()){dragVertex=-1;return true;}
            var p=mapPoints.get(dragVertex);
            UiClient.sendAction("district.move",dragVertex+","+p.x()+","+p.z());dragVertex=-1;return true;
        }
        return super.mouseReleased(x,y,button);
    }

    private void drawTicker(GuiGraphics g,int x,int y,int right,long now){
        int w=right-x;
        g.fill(x,y,right,y+15,doc.ink);
        g.fill(x,y+14,right,y+15,doc.accent);
        if(w<60)return;
        StringBuilder text=new StringBuilder();
        for(var e:liveTicker)if(e.isJsonPrimitive()){
            if(!text.isEmpty())text.append("     /     ");
            text.append(e.getAsString());
        }
        if(text.isEmpty())return;
        String line=text.toString();
        if(!line.equals(tickerText))tickerText=line;
        int period=font.width(line)+48;
        tickerOffset=(tickerOffset+dt*doc.tickerSpeed/1000)%Math.max(1,period);
        g.enableScissor(x+7,y+1,right-7,y+14);
        try{
            for(int at=x+7-(int)tickerOffset;at<right;at+=period)
                g.drawString(font,line,at,y+4,doc.line,false);
        }finally{g.disableScissor();}
    }
    private void localButton(GuiGraphics g,int x,int y,int w,int h,String label,String action,String raw,int mx,int my,boolean active){
        if(w<=0)return;
        Zone z=new Zone(x,y,w,h,action,raw,action+"\u0000"+raw);
        g.fill(x,y,x+w,y+h,active?doc.accent:doc.rail);
        if(!active)drawZone(g,z,mx,my,false);
        g.drawString(font,fit(label,w-8),x+4,y+(h-9)/2,active?doc.surface:doc.ink,false);
        if(!action.isBlank())addClipped(z,contentX,contentY,contentW,contentH);
    }
    private int calendar(GuiGraphics g,int x,int y,int w,int mx,int my,boolean draw){
        JsonObject data=object(model,"calendar");
        if(!data.has("month"))return 0;
        int start=integer(data,"start",0,0,6),days=integer(data,"days",31,28,31);
        int weeks=(start+days+6)/7, gap=3, cellW=Math.max(1,(w-6*gap)/7), cellH=30;
        int h=48+weeks*(cellH+gap)+8;
        if(!draw)return h;
        String month=string(data,"month",""),today=string(data,"today","");
        int tickets=integer(data,"tickets",0,0,100000),streak=integer(data,"streak",0,0,100000);
        Set<Integer> done=new HashSet<>();
        for(var e:array(data,"checked"))try{done.add(e.getAsInt());}catch(RuntimeException ignored){}
        localButton(g,x,y,36,21,"上月","ck.prev","",mx,my,false);
        localButton(g,x+w-36,y,36,21,"下月","ck.next","",mx,my,false);
        g.drawString(font,fit(month,Math.max(1,w-78)),x+Math.max(39,(w-font.width(month))/2),y+7,doc.ink,false);
        g.drawString(font,fit("连续签到 "+streak+" 天    补签券 "+tickets,w),x,y+26,doc.muted,false);
        String[] week={"一","二","三","四","五","六","日"};
        for(int i=0;i<7;i++)g.drawString(font,week[i],x+i*(cellW+gap)+Math.max(0,(cellW-font.width(week[i]))/2),y+38,doc.muted,false);
        for(int d=1;d<=days;d++){
            int slot=start+d-1,bx=x+slot%7*(cellW+gap),by=y+48+slot/7*(cellH+gap);
            String date=month+"-"+String.format(Locale.ROOT,"%02d",d);
            boolean current=date.equals(today),future=date.compareTo(today)>0,checked=done.contains(d);
            boolean expired=false;
            try{expired=java.time.LocalDate.parse(date).isBefore(java.time.LocalDate.parse(today).minusDays(60));}catch(RuntimeException ignored){}
            String action=!checked&&!future&&!expired?(current?"ck.do":tickets>0?"ck.makeup":""):"";
            g.fill(bx,by,bx+cellW,by+cellH,checked?doc.hover:doc.rail);
            if(current)g.fill(bx,by,bx+cellW,by+2,doc.accent);
            int color=checked?doc.accent:future?doc.muted:doc.ink;
            g.drawString(font,Integer.toString(d),bx+4,by+5,color,false);
            String state=checked?"已签":future?"":current?"签到":tickets>0&&!expired?"补签":"未签";
            g.drawString(font,fit(state,cellW-7),bx+4,by+18,color,false);
            if(!action.isBlank()){
                Zone z=new Zone(bx,by,cellW,cellH,action,date,action+"\u0000"+date);
                if(z.contains(mx,my))g.fill(bx,by+cellH-2,bx+cellW,by+cellH,doc.accent);
                addClipped(z,contentX,contentY,contentW,contentH);
            }
        }
        return h;
    }
    private int insurance(GuiGraphics g,int x,int y,int w,int mx,int my,boolean draw){
        var data=object(model,"backup");
        if(!data.has("time")){if(draw)g.drawString(font,"尚无备份",x,y+4,doc.muted,false);return 22;}
        boolean side=w>=280;
        int left=side?Math.min(116,w/3):w;
        int rx=side?x+left+10:x,ry=side?y:y+48,rw=side?w-left-10:w;
        int columns=Math.max(1,Math.min(9,(rw-4)/18));
        int slot=Math.max(18,Math.min(27,(rw-4)/columns));
        int equipmentRows=(5+columns-1)/columns;
        int h=ry-y+18+slot*(equipmentRows+(36+columns-1)/columns)+12;
        if(!draw)return h;
        g.fill(x,y,x+left,y+42,doc.rail);
        g.drawString(font,fit(flag(data,"pinned",false)?"更新前备份":"最新备份",left-10),x+5,y+5,doc.muted,false);
        g.drawString(font,fit(string(data,"time",""),left-10),x+5,y+17,doc.ink,false);
        g.drawString(font,integer(data,"count",0,0,1000)+" 个物品槽",x+5,y+29,doc.muted,false);
        g.drawString(font,"装备 / 副手",rx,ry+2,doc.muted,false);
        int by=ry+15;
        var armor=array(data,"armor");var offhand=array(data,"offhand");
        for(int i=0;i<4;i++)itemSlot(g,armor,3-i,rx+i%columns*slot,by+i/columns*slot,slot,mx,my);
        itemSlot(g,offhand,0,rx+4%columns*slot,by+4/columns*slot,slot,mx,my);
        var storage=array(data,"storage");
        for(int i=0;i<36;i++){
            int index=i<27?i+9:i-27;
            itemSlot(g,storage,index,rx+(i%columns)*slot,by+equipmentRows*slot+4+(i/columns)*slot,slot,mx,my);
        }
        return h+8;
    }
    private void itemSlot(GuiGraphics g,JsonArray a,int i,int x,int y,int size,int mx,int my){
        g.fill(x,y,x+size-2,y+size-2,doc.rail);
        g.fill(x,y,x+size-2,y+1,doc.line);
        if(i>=a.size()||!a.get(i).isJsonObject())return;
        var item=a.get(i).getAsJsonObject();String id=string(item,"id","");
        if(id.isBlank())return;
        ResourceLocation key=ResourceLocation.tryParse(id);
        boolean known=key!=null&&BuiltInRegistries.ITEM.containsKey(key);
        ItemStack stack=new ItemStack(known?BuiltInRegistries.ITEM.get(key):net.minecraft.world.item.Items.BARRIER);
        int count=integer(item,"count",1,1,99999);
        g.renderFakeItem(stack,x+(size-18)/2,y+(size-18)/2);
        if(count>1){String n=Integer.toString(count);g.drawString(font,n,x+size-3-font.width(n),y+size-11,doc.ink,true);}
        if(inputReady&&inside(mx,my,x,y,size-2,size-2)&&inside(mx,my,contentX,contentY,contentW,contentH)){
            previewTooltip=Component.literal(string(item,"name",id)+" ×"+count+(known?"":" / "+id));
            g.fill(x,y+size-3,x+size-2,y+size-2,doc.accent);
        }
    }
    private int aura(GuiGraphics g,int x,int y,int w,int mx,int my,boolean draw){
        List<JsonObject> choices=new ArrayList<>();
        for(var e:array(model,"buttons"))if(e.isJsonObject()&&"aura.go".equals(string(e.getAsJsonObject(),"action","")))choices.add(e.getAsJsonObject());
        if(choices.isEmpty())return 0;
        if(selectedAura.isBlank()){selectedAura=string(model,"equippedAura","");if(selectedAura.isBlank())selectedAura=string(choices.getFirst(),"raw","");}
        JsonObject chosen=choices.stream().filter(b->selectedAura.equals(string(b,"raw",""))).findFirst().orElse(choices.getFirst());
        boolean side=w>=200;
        int modelW=side?Math.min(136,w/2):w,modelH=136;
        int listX=side?x+modelW+9:x,listY=side?y:y+modelH+25,listW=side?w-modelW-9:w;
        int perPage=6;
        int pages=(choices.size()+perPage-1)/perPage;
        auraPage=Math.max(0,Math.min(pages-1,auraPage));
        int from=auraPage*perPage,to=Math.min(choices.size(),from+perPage);
        int h=Math.max(modelH+25,listY-y+perPage*22+24)+8;
        if(!draw)return h;
        g.fillGradient(x,y,x+modelW,y+modelH,doc.rail,doc.surface);
        var player=Minecraft.getInstance().player;
        if(player!=null&&modelW>=30&&y+modelH>contentY&&y<contentY+contentH){
            InventoryScreen.renderEntityInInventoryFollowsAngle(g,x+6,y+9,x+modelW-6,y+modelH-12,Math.min(48,modelW/3),0.0625f,0.25f,0,player);
            if(!selectedAura.equals("FIELD_RIG"))previewAura(g,x,y,modelW,modelH,selectedAura);
            else g.drawString(font,fit("装备后显示",modelW-10),x+5,y+modelH-10,doc.muted,false);
        }
        g.drawString(font,fit(string(chosen,"label",""),modelW-10),x+5,y+5,doc.ink,false);
        localButton(g,x,y+modelH+3,modelW,20,string(chosen,"hint","装备"),"aura.go",string(chosen,"raw",""),mx,my,true);
        for(int i=from;i<to;i++){
            var b=choices.get(i);String raw=string(b,"raw","");
            localButton(g,listX,listY+(i-from)*22,listW,20,string(b,"label",""),"$aura",raw,mx,my,raw.equals(selectedAura));
        }
        int py=listY+perPage*22;
        if(auraPage>0)localButton(g,listX,py,Math.min(35,listW/3),20,"上一页","$auraPrev","",mx,my,false);
        if(auraPage+1<pages)localButton(g,listX+listW-Math.min(35,listW/3),py,Math.min(35,listW/3),20,"下一页","$auraNext","",mx,my,false);
        g.drawString(font,(auraPage+1)+"/"+pages,listX+listW/2-10,py+6,doc.muted,false);
        return h;
    }
    private void previewAura(GuiGraphics g,int x,int y,int w,int h,String type){
        double time=System.nanoTime()/1e9;
        int cx=x+w/2,top=y+12,bottom=y+h-22,mid=(top+bottom)/2;
        g.enableScissor(x,y,x+w,y+h);
        try{
            switch(type){
                case "STARDUST" -> ring(g,time,cx,mid,4,w*.35,7,time*.12,"glitter_7",1,1,1,1,8,3);
                case "NOTE_CIRCLE" -> ring(g,time,cx,mid,5,w*.34,5,time*.20,"note",1,1,1,1,8,2);
                case "RAIN_VEIL" -> {
                    fall(g,time,cx,top,bottom,10,w*.32,"drip_fall",.72f,.88f,1,1,8,.22);
                    ring(g,time,cx,bottom-4,6,w*.30,2,time*.05,"drip_hang",.72f,.88f,1,.9f,7,1);
                }
                case "SNOW_VEIL" -> fall(g,time,cx,top,bottom,10,w*.34,"generic_7",1,1,1,1,8,.14);
                case "ASH_DRIFT" -> rise(g,time,cx,top,bottom,7,w*.26,"generic_0",.48f,.48f,.54f,1,7,.12);
                case "VOID_ECHO" -> {
                    rise(g,time,cx,top,bottom,7,w*.30,"generic_0",.62f,.35f,.92f,1,8,.16);
                    ring(g,time,cx,bottom-6,6,w*.32,3,time*.15,"generic_0",.62f,.35f,.92f,.85f,7,1);
                }
                case "GLEAM_DUST" -> {
                    ring(g,time,cx,mid,7,w*.33,5,time*.11,"generic_0",.43f,.82f,.78f,1,7,2);
                    ring(g,time,cx,mid+5,5,w*.22,3,-time*.16,"generic_0",.96f,.98f,1,.9f,6,1);
                }
                case "HEARTBEAT" -> {
                    double pulse=.5+Math.sin(time*2.2)*.12;
                    ring(g,time,cx,mid,8,w*pulse,5,time*.35,"generic_0",.86f,.16f,.24f,1,7,1);
                    particle(g,"heart",cx-4,mid-4,8,1,1,1,.95f);
                }
                case "BUBBLE_WELL" -> rise(g,time,cx,top,bottom,6,w*.24,"bubble",.65f,.85f,1,1,7,.18);
                case "DRAGON_SOUL" -> {
                    ring(g,time,cx,mid,8,w*.34,7,time*.10,"generic_5",.78f,.55f,1,1,8,2);
                    ring(g,time,cx,bottom-4,4,w*.22,2,-time*.14,"soul_fire_flame",1,1,1,.9f,7,1);
                }
                case "GOLD_ORBIT" -> {
                    ring(g,time,cx,mid,8,w*.34,9,time*.16,"generic_0",1,.78f,.16f,1,7,2);
                    ring(g,time,cx,bottom-3,4,w*.20,2,time*.08,"flame",1,1,1,.9f,7,1);
                }
                case "ELECTRIC_HALO" -> {
                    ring(g,time,cx,mid-4,8,w*.30,3,time*.35,"glow",.55f,.9f,1,1,7,1);
                    ring(g,time,cx,mid+4,6,w*.20,2,-time*.20,"critical_hit",1,1,1,.9f,7,1);
                }
                case "FIREFLY" -> ring(g,time,cx,mid,4,w*.28,13,time*.07,"glow",.65f,1,.55f,1,8,3);
                case "WITCH_RING" -> ring(g,time,cx,bottom-6,10,w*.34,3,time*.14,"spell_0",.78f,.48f,1,1,7,1);
                case "CLOUD_PUFF" -> ring(g,time,cx,bottom-8,7,w*.30,4,time*.04,"generic_7",.92f,.94f,1,.85f,9,1);
                case "COPPER_PATINA" -> ring(g,time,cx,mid,8,w*.30,5,time*.22,"glow",.35f,.78f,.65f,1,7,2);
                case "NETHER_FLAME" -> {
                    rise(g,time,cx,top,bottom,6,w*.20,"soul_fire_flame",.55f,.65f,1,1,7,.14);
                    rise(g,time,cx,top,bottom,4,w*.35,"soul_0",.45f,.55f,1,.7f,6,.10);
                }
                case "SPORE_FALL" -> fall(g,time,cx,top,bottom,9,w*.30,"drip_fall",.55f,.9f,.55f,1,7,.16);
                case "SAKURA" -> fall(g,time,cx,top,bottom,10,w*.32,"cherry_0",.95f,.68f,.82f,1,6,.15);
                case "TOTEM_BLESS" -> {
                    ring(g,time,cx,mid,6,w*.28,6,time*.11,"glitter_7",.65f,1,.55f,1,8,2);
                    ring(g,time,cx,mid+6,4,w*.18,3,-time*.18,"glint",.75f,1,.6f,1,7,1);
                }
                case "SPARKLE_RING" -> {
                    ring(g,time,cx,mid-3,10,w*.30,4,time*.28,"spark_7",1,.9f,.5f,1,7,1);
                    ring(g,time,cx,mid+3,4,w*.18,3,-time*.2,"glitter_7",1,1,1,1,7,1);
                }
                case "SCULK_WHISPER" -> ring(g,time,cx,mid,6,w*.28,5,time*.12,"sculk_soul_0",.35f,.75f,.72f,1,8,2);
                case "ENCHANT_DRIFT" -> spiral(g,time,cx,mid,6,w*.30,11,"sga_a",.9f,.85f,1,1,8);
                case "GLEAM_GLYPH" -> {
                    spiral(g,time,cx,mid,8,w*.30,12,"sga_a",.75f,.95f,.92f,1,8);
                    ring(g,time,cx,bottom-4,5,w*.22,2,-time*.12,"generic_0",.55f,.9f,.88f,.9f,7,1);
                }
                case "AURORA" -> rainbowRing(g,time,cx,mid,8,w*.34,8,time*.15);
                default -> ring(g,time,cx,mid,6,w*.28,6,time*.1,"generic_0",.75f,.85f,1,1,7,1);
            }
        }finally{g.setColor(1,1,1,1);g.disableScissor();}
    }

    /** 用原版粒子材质在预览框里重放服务端的实际粒子形状，而不是画色块。 */
    private void particle(GuiGraphics g,String texture,int x,int y,int size,float r,float gr,float b,float a){
        int ts=texture.startsWith("cherry_")?3:(texture.startsWith("sculk_soul")||texture.equals("soul_0")?16:8);
        g.setColor(r,gr,b,a);
        g.blit(ResourceLocation.fromNamespaceAndPath("minecraft","textures/particle/"+texture+".png"),x,y,0f,0f,size,size,ts,ts);
    }
    private void ring(GuiGraphics g,double t,int cx,int cy,int count,double rx,double ry,double spin,String tex,float r,float gr,float b,float a,int size,double bob){
        for(int i=0;i<count;i++){
            double ang=spin+i*Math.PI*2/count;
            particle(g,tex,(int)(cx+Math.cos(ang)*rx),(int)(cy+Math.sin(ang)*ry+Math.sin(t*2.1+i*1.7)*bob),size,r,gr,b,a);
        }
    }
    private void fall(GuiGraphics g,double t,int cx,int top,int bottom,int count,double rx,String tex,float r,float gr,float b,float a,int size,double speed){
        for(int i=0;i<count;i++){
            double ph=(i*.173+t*speed)%1;
            particle(g,tex,cx+(int)(Math.cos(i*2.399+t*.25)*rx),top+(int)(ph*(bottom-top)),size,r,gr,b,a);
        }
    }
    private void rise(GuiGraphics g,double t,int cx,int top,int bottom,int count,double rx,String tex,float r,float gr,float b,float a,int size,double speed){
        for(int i=0;i<count;i++){
            double ph=(i*.191+t*speed)%1;
            particle(g,tex,cx+(int)(Math.cos(i*2.399+t*.20)*rx),bottom-(int)(ph*(bottom-top)),size,r,gr,b,a);
        }
    }
    private void spiral(GuiGraphics g,double t,int cx,int cy,int count,double rx,double h,String tex,float r,float gr,float b,float a,int size){
        for(int i=0;i<count;i++){
            double ang=t*.6+i*Math.PI*2/count;
            particle(g,tex,(int)(cx+Math.cos(ang)*rx),(int)(cy+Math.sin(t*.35+i*1.3)*h),size,r,gr,b,a);
        }
    }
    private void rainbowRing(GuiGraphics g,double t,int cx,int cy,int count,double rx,double ry,double spin){
        for(int i=0;i<count;i++){
            double ang=spin+i*Math.PI*2/count;
            java.awt.Color c=java.awt.Color.getHSBColor((float)((t*.2+i/(double)count)%1),.8f,1f);
            particle(g,"generic_0",(int)(cx+Math.cos(ang)*rx),(int)(cy+Math.sin(ang)*ry),8,c.getRed()/255f,c.getGreen()/255f,c.getBlue()/255f,1f);
        }
    }

    private int layout(GuiGraphics g,int x,int y,int w,int mx,int my,boolean draw) {
        int cursor=y;
        if(draw)mapVisible=false;
        if(pageId.equals("music-history")){
            if(draw){
                g.drawString(font,"播放历史",x,cursor,doc.ink,false);
                int tabW=Math.min(88,(w-6)/2);
                localButton(g,x,cursor+16,tabW,20,"本地 "+MusicHistory.size(),"$localHistory","",mx,my,!serverHistory);
                localButton(g,x+tabW+5,cursor+16,tabW,20,"服务端","$serverHistory","",mx,my,serverHistory);
            }
            cursor+=44;
            if(localHistory())return cursor-y+historyRows(g,x,cursor,w,mx,my,draw);
        }
        if(menuSearch())cursor+=drawSearch(g,x,cursor,w,mx,my,draw);
        for(UiDocument.Block block:blocks) {
            if(!block.label().isEmpty() && !block.type().equals("label")) {
                if(draw) g.drawString(font,fit(block.label(),w),x,cursor,doc.muted,false);
                cursor+=14;
            }
            switch(block.type()) {
                case "calendar" -> cursor+=calendar(g,x,cursor,w,mx,my,draw);
                case "insurance" -> cursor+=insurance(g,x,cursor,w,mx,my,draw);
                case "aura" -> cursor+=aura(g,x,cursor,w,mx,my,draw);
                case "district" -> cursor+=districtMap(g,x,cursor,w,draw);
                case "workspace" -> cursor+=workspace(g,x,cursor,w,mx,my,draw);
                case "music" -> cursor+=music(g,x,cursor,w,"compact".equals(block.style()),draw);
                case "heading" -> {
                    String title=string(model,"title","ECOS"),sub=string(model,"subtitle","");
                    if(draw) {
                        g.pose().pushPose();
                        g.pose().translate(x,cursor,0);
                        g.pose().scale(1.5f,1.5f,1);
                        g.drawString(font,fit(title,(int)(w/1.5)),0,0,doc.ink,false);
                        g.pose().popPose();
                    }
                    cursor+=22;
                    if(!sub.isBlank()) cursor=wrap(g,sub,x,cursor,w,doc.muted,draw)+5;
                    cursor+=5;
                    if(!formAction().isBlank())cursor+=drawSearch(g,x,cursor,w,mx,my,draw);
                }
                case "text" -> {
                    for(JsonElement e:array(model,"text")) if(e.isJsonPrimitive()) {
                        int start=cursor;
                        cursor=wrap(g,e.getAsString(),x+5,cursor+5,Math.max(1,w-10),doc.ink,draw)+5;
                        if(draw) g.fill(x,start,x+w,start+1,doc.line);
                    }
                    cursor+=5;
                }
                case "actions" -> {
                    JsonArray actions=array(model,"buttons");
                    int cols=Math.max(1,Math.min(block.columns(),w/112));
                    boolean launcher=block.style().equals("launcher");
                    int gap=launcher?8:6, cellW=Math.max(1,(w-(cols-1)*gap)/cols), cellH=launcher?52:34, i=0;
                    for(JsonElement e:actions) {
                        if(!e.isJsonObject()) continue;
                        JsonObject b=e.getAsJsonObject();
                        String action=string(b,"action",""),raw=string(b,"raw","");
                        if(!block.matches(action)) continue;
                        if(!formAction().isBlank()&&formAction().equals(action)&&raw.isBlank())continue;
                        if(pageId.equals("checkin")&&model.has("calendar")&&blocks.stream().anyMatch(v->v.type().equals("calendar")))continue;
                        if(pageId.equals("aura")&&action.equals("aura.go")&&blocks.stream().anyMatch(v->v.type().equals("aura")))continue;
                        if(pageId.equals("insurance")&&action.equals("ins.preview")&&blocks.stream().anyMatch(v->v.type().equals("insurance")))continue;
                        if(menuSearch() && (action.equals("music.search")||action.equals("ms.retry")||action.equals("music.id")))continue;
                        if(model.has("trail") && action.equals("list.back") && string(b,"label","").contains("← 返回")) continue;
                        int bx=x+(i%cols)*(cellW+gap),by=cursor+(i/cols)*(cellH+gap);
                        Zone z=new Zone(bx,by,cellW,cellH,action,raw,action+"\u0000"+raw);
                        if(draw && z.intersects(contentX,contentY,contentW,contentH)) {
                            if(!action.isBlank()){
                                g.fill(bx,by,bx+cellW,by+cellH,doc.rail);
                                drawZone(g,z,mx,my,false);
                            }
                            g.fill(bx,by+cellH-1,bx+cellW,by+cellH,doc.line);
                            if(launcher) {
                                ItemStack icon=icons.computeIfAbsent(action,key->{
                                    ResourceLocation id=ResourceLocation.tryParse(doc.icon(key));
                                    return id!=null && BuiltInRegistries.ITEM.containsKey(id)?new ItemStack(BuiltInRegistries.ITEM.get(id)):ItemStack.EMPTY;
                                });
                                if(!icon.isEmpty()) g.renderFakeItem(icon,bx+8,by+5);
                                else {
                                    g.fill(bx+8,by+8,bx+19,by+10,doc.accent);
                                    g.fill(bx+8,by+11,bx+10,by+19,doc.accent);
                                }
                                g.drawString(font,fit(string(b,"label",""),cellW-22),bx+8,by+24,doc.ink,false);
                                g.drawString(font,fit(string(b,"hint",""),cellW-16),bx+8,by+37,doc.muted,false);
                                if(cellW>=26) g.drawString(font,">",bx+cellW-12,by+8,doc.accent,false);
                            } else {
                                int pad=8;
                                String avatar=string(b,"avatar","");
                                if(!avatar.isBlank()&&cellW>=66){
                                    try{
                                        var conn=Minecraft.getInstance().getConnection();
                                        var info=conn==null?null:conn.getPlayerInfo(UUID.fromString(avatar));
                                        if(info!=null){net.minecraft.client.gui.components.PlayerFaceRenderer.draw(g,info.getSkin(),bx+7,by+6,22);pad=35;}
                                    }catch(RuntimeException ignored){}
                                }
                                g.drawString(font,fit(string(b,"label",""),cellW-pad-16),bx+pad,by+7,doc.ink,false);
                                g.drawString(font,fit(action.equals("music.hist")?MusicHistory.size()+" 条本地记录":string(b,"hint",""),cellW-pad-8),bx+pad,by+21,doc.muted,false);
                                if(!action.isBlank()&&cellW>=26) g.drawString(font,">",bx+cellW-12,by+7,doc.accent,false);
                            }
                            if(!action.isBlank()) addClipped(z,contentX,contentY,contentW,contentH);
                        }
                        i++;
                    }
                    if(i==0) {
                        if(pageId.equals("checkin")&&model.has("calendar"))continue;
                        if(block.include().isEmpty() && block.exclude().isEmpty()) {
                            if(draw) g.drawString(font,fit(doc.empty,w),x,cursor,doc.muted,false);
                            cursor+=18;
                        }
                    } else cursor+=((i+cols-1)/cols)*(cellH+gap);
                }
                case "divider" -> { if(draw) g.fill(x,cursor,x+w,cursor+1,doc.line); cursor+=block.size()+1; }
                case "label" -> { if(draw) g.drawString(font,fit(block.label(),w),x,cursor,doc.muted,false); cursor+=15; }
                case "space" -> cursor+=block.size();
            }
        }
        return cursor-y;
    }
    private int historyRows(GuiGraphics g,int x,int y,int w,int mx,int my,boolean draw){
        var entries=MusicHistory.entries();
        int cursor=y;
        boolean replay=flag(model,"musicHistory",false);
        if(!historyMessage.isBlank()){
            if(draw)g.drawString(font,fit(historyMessage,w),x,cursor,doc.muted,false);
            cursor+=15;
        }
        if(entries.isEmpty()){
            if(draw)g.drawString(font,"暂无本地播放记录",x,cursor,doc.muted,false);
            return cursor-y+20;
        }
        var fmt=java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(java.time.ZoneId.systemDefault());
        for(var e:entries){
            int by=cursor, h=46;
            if(draw&&by+h>contentY&&by<contentY+contentH){
                g.fill(x,by,x+w,by+h-3,doc.rail);
                int cover=32;
                if(!MusicCoverCache.draw(g,e.cover(),x+4,by+5,cover))
                    g.renderFakeItem(new ItemStack(net.minecraft.world.item.Items.MUSIC_DISC_CAT),x+12,by+13);
                int tx=x+42, tw=Math.max(1,w-48);
                boolean canReplay=replay&&e.id().matches("[A-Za-z0-9_-]{1,100}")&&(e.api()==null||e.api().isBlank()||e.api().matches("[A-Za-z0-9_-]{1,50}"));
                int bw=canReplay&&w>=130?36:0;
                g.drawString(font,fit(e.name(),tw-bw),tx,by+5,doc.ink,false);
                String artist=Objects.toString(e.artist(),"");
                String album=Objects.toString(e.album(),"");
                g.drawString(font,fit(artist+(album.isBlank()?"":" / "+album),tw-bw),tx,by+17,doc.muted,false);
                String caller=Objects.toString(e.caller(),"");
                String time=fmt.format(java.time.Instant.ofEpochMilli(e.observed()));
                g.drawString(font,fit(time+(caller.isBlank()?"":" · "+caller),tw-bw),tx,by+29,doc.muted,false);
                if(bw>0)localButton(g,x+w-bw-4,by+11,bw,22,"点歌","music.history.play",Objects.toString(e.api(),"")+"|"+e.id(),mx,my,false);
                if(inside(mx,my,x,by,w,h-3)&&inside(mx,my,contentX,contentY,contentW,contentH))
                    previewTooltip=Component.literal(e.name()+" / "+artist+" / "+time);
            }
            cursor+=h;
        }
        return cursor-y;
    }

    private int drawSearch(GuiGraphics g,int x,int y,int w,int mx,int my,boolean draw){
        if(w<80)return 0;
        int height=menuSearch()?40:30;
        if(!draw)return height;
        if(y<contentY||y+24>contentY+contentH)return height;
        int buttonW=38,modeW=menuSearch()&&pageId.equals("music")?30:0;
        int fieldW=Math.max(16,w-buttonW-modeW-8);
        if(search==null){
            String hint=string(model,"formHint","歌曲或歌手");
            search=new EditBox(font,x,y,fieldW,22,Component.literal(hint));
            search.setMaxLength(switch(formAction()){case "grant.lookup"->16;case "grant.amount"->5;case "district.name"->64;default->100;});
            search.setValue(menuSearch()?string(model,"query",""):string(model,"formValue",""));
            search.setHint(Component.literal(hint));
        }
        search.setX(x);search.setY(y);search.setWidth(fieldW);
        search.setEditable(!searchBusy);searchVisible=true;
        search.render(g,mx,my,0);
        Zone submit=new Zone(x+fieldW+4,y,buttonW,22,"$search","","$search");
        g.fill(submit.x,submit.y,submit.x+submit.w,submit.y+submit.h,doc.accent);
        g.drawString(font,fit(string(model,"formButton",idMode?"点歌":"搜索"),buttonW-8),submit.x+5,y+7,doc.surface,false);
        addClipped(submit,contentX,contentY,contentW,contentH);
        if(modeW>0){
            Zone mode=new Zone(x+w-modeW,y,modeW,22,"$searchMode","","$searchMode");
            g.fill(mode.x,mode.y,mode.x+mode.w,mode.y+mode.h,doc.rail);
            g.drawString(font,idMode?"歌名":"ID",mode.x+5,y+7,doc.ink,false);
            addClipped(mode,contentX,contentY,contentW,contentH);
        }
        if(menuSearch()&&!searchMessage.isBlank())g.drawString(font,fit(searchMessage,w),x,y+27,doc.muted,false);
        return height;
    }

    private int wrap(GuiGraphics g,String s,int x,int y,int w,int color,boolean draw) {
        for(FormattedCharSequence line:font.split(Component.literal(s),Math.max(1,w))) {
            if(draw) g.drawString(font,line,x,y,color,false);
            y+=11;
        }
        return y;
    }
    private void drawZone(GuiGraphics g,Zone z,int mx,int my,boolean active) {
        boolean inside=z.contains(mx,my) && (z.action.startsWith("tab:")?inside(mx,my,navX,navY,navW,navH):(z.action.equals("$close")||z.action.equals("nav.back"))||inside(mx,my,contentX,contentY,contentW,contentH));
        double t=Motion.approach(hover.getOrDefault(z.key,0.0),inside?1:0,dt,doc.hoverMs);
        hover.put(z.key,t);
        if(active || t>0.005) g.fill(z.x,z.y,z.x+z.w,z.y+z.h,Motion.mix(doc.rail,doc.hover,active?1:t));
        if(keyboard && focused.equals(z.key)) {
            g.fill(z.x,z.y,z.x+z.w,z.y+1,doc.accent);
            g.fill(z.x,z.y+z.h-1,z.x+z.w,z.y+z.h,doc.accent);
        }
    }
    private void addClipped(Zone z,int x,int y,int w,int h) {
        int l=Math.max(x,z.x),t=Math.max(y,z.y),r=Math.min(x+w,z.x+z.w),b=Math.min(y+h,z.y+z.h);
        if(r>l && b>t) zones.add(new Zone(l,t,r-l,b-t,z.action,z.raw,z.key));
    }
    @Override public boolean mouseClicked(double x,double y,int button) {
        if(!inputReady || closing!=0) return false;
        if(button==3 && canBack()) { UiClient.sendAction("nav.back",""); return true; }
        if(button!=0) return false;
        keyboard=false;
        if(mapClick(x,y))return true;
        if(searchVisible && search!=null && search.mouseClicked(x,y,button)){search.setFocused(true);return true;}
        if(search!=null)search.setFocused(false);
        for(int i=zones.size()-1;i>=0;i--) {
            Zone z=zones.get(i);
            if(z.contains(x,y)) { focused=z.key; activate(z); return true; }
        }
        return super.mouseClicked(x,y,button);
    }
    private void activate(Zone z) {
        if(!inputReady || closing!=0) return;
        if(z.action.equals("$localHistory")||z.action.equals("$serverHistory")){
            serverHistory=z.action.equals("$serverHistory");scroll=targetScroll=0;historyMessage="";return;
        }
        if(z.action.equals("$aura")){selectedAura=z.raw;return;}
        if(z.action.equals("$auraPrev")){auraPage=Math.max(0,auraPage-1);return;}
        if(z.action.equals("$auraNext")){auraPage++;return;}
        if(z.action.equals("$search")){submitSearch();return;}
        if(z.action.equals("$searchMode")){if(!searchBusy){idMode=!idMode;search.setValue("");search.setHint(Component.literal(idMode?"歌曲 ID":"歌曲或歌手"));search.setFocused(true);}return;}
        if(z.action.equals("$close") || z.action.equals("close")) onClose();
        else if(!z.action.isBlank() && !z.action.equals("tab:"+pageId)) UiClient.sendAction(z.action,z.raw);
    }
    @Override public boolean mouseScrolled(double x,double y,double sx,double sy) {
        if(!inputReady || closing!=0) return false;
        if(mapVisible&&inside(x,y,mapX,mapY,mapW,mapH)&&dragVertex<0){
            double before=mapScale;
            mapScale=Math.max(.000003,Math.min(8,mapScale*Math.pow(1.25,sy!=0?sy:sx)));
            mapCenterX=Math.max(-30000000,Math.min(30000000,mapCenterX+(x-mapX-mapW/2.0)*(1/before-1/mapScale)));
            mapCenterZ=Math.max(-30000000,Math.min(30000000,mapCenterZ+(y-mapY-mapH/2.0)*(1/before-1/mapScale)));
            mapManual=true;return true;
        }
        if(inside(x,y,navX,navY,navW,navH)) navTarget=Math.max(0,Math.min(navMax,navTarget-(sy!=0?sy:sx)*30));
        else if(inside(x,y,contentX,contentY,contentW,contentH)) targetScroll=Math.max(0,Math.min(maxScroll,targetScroll-sy*38));
        else return false;
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods) {
        if(closing!=0) return true;
        if(!inputReady) { if(key==256) onClose(); return true; }
        if(searchVisible && search!=null && search.isFocused()){
            if(key==257||key==335){submitSearch();return true;}
            if(key==256||key==258){search.setFocused(false);return true;}
            if(search.keyPressed(key,scan,mods))return true;
        }
        if(key==263 && (mods&4)!=0 && canBack()) { UiClient.sendAction("nav.back",""); return true; }
        if(key==258 && !zones.isEmpty()) {
            int current=-1;
            for(int i=0;i<zones.size();i++) if(zones.get(i).key.equals(focused)) {current=i;break;}
            focused=zones.get(Math.floorMod(current<0?((mods&1)!=0?zones.size()-1:0):current+((mods&1)!=0?-1:1),zones.size())).key;
            keyboard=true; return true;
        }
        if((key==257 || key==335) && keyboard) for(Zone z:zones) if(z.key.equals(focused)) {activate(z);return true;}
        if(key==264 || key==265 || key==267 || key==266) {
            targetScroll=Math.max(0,Math.min(maxScroll,targetScroll+(key==264?32:key==265?-32:key==267?contentH:-contentH)));return true;
        }
        return super.keyPressed(key,scan,mods);
    }
    @Override public boolean charTyped(char c,int mods){
        return searchVisible&&search!=null&&search.isFocused()&&search.charTyped(c,mods)||super.charTyped(c,mods);
    }
    private boolean canBack() {
        try { return model.has("back") && model.get("back").getAsBoolean(); }
        catch(RuntimeException ex) { return false; }
    }
    private String navLabel(JsonObject tab) {
        int count=integer(tab,"count",0,0,9999);
        if("inbox".equals(string(tab,"id","")) && EcosHud.unread()>=0) count=EcosHud.unread();
        return string(tab,"label","")+(count>0?" "+(count>99?"99+":count):"");
    }
    @Override public void onClose() {
        if(closing!=0) return;
        closing=System.nanoTime();
        closeFrom=opened==0?0:Motion.progress(opened,closing,doc.openMs);
        inputReady=false; zones.clear();
        if(closeFrom==0 || doc.closeMs==0) finishClose();
    }
    @Override public void removed(){districtTerrain.close();super.removed();}
    private void finishClose() { UiClient.sendAction("close",""); super.onClose(); }
    @Override public boolean isPauseScreen() { return false; }
    private String fit(String s,int w) { if(w<=0)return ""; return font.width(s)<=w?s:font.plainSubstrByWidth(s,Math.max(0,w-font.width("…")))+"…"; }
    private static boolean inside(double mx,double my,int x,int y,int w,int h) {return mx>=x&&mx<x+w&&my>=y&&my<y+h;}
    private record Zone(int x,int y,int w,int h,String action,String raw,String key) {
        boolean contains(double mx,double my) {return inside(mx,my,x,y,w,h);}
        boolean intersects(int l,int t,int ww,int hh) {return x<l+ww&&x+w>l&&y<t+hh&&y+h>t;}
    }
}
