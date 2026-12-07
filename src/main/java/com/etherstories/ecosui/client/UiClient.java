package com.etherstories.ecosui.client;

import com.etherstories.ecosui.EcosUi;
import com.etherstories.ecosui.net.UiPayload;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Objects;

/** 握手、缓存同步与界面生命周期。 */
@EventBusSubscriber(modid = EcosUi.MODID, value = Dist.CLIENT)
public final class UiClient {
    private static final Logger LOG = LoggerFactory.getLogger("ecos-ui");
    private static final Gson GSON = new Gson();

    private static boolean helloSent;
    private static boolean helloOk;
    private static boolean allowed;
    private static boolean failed;
    private static int ticks;
    private static int helloWait;
    private static int helloRetries;

    private static String transfer;
    private static String[] chunks;
    private static String pendingVersion;
    private static String pendingSequence,pendingPublicationDate;
    private static int expectedChars;
    private static long lastChunk;

    private static String modTransfer, modVersion, modSha;
    private static String[] modChunks;
    private static int modSize;
    private static long lastModChunk;

    enum UpdateState { NONE, AVAILABLE, DOWNLOADING, DONE, FAILED }
    private static volatile UpdateState updateState = UpdateState.NONE;
    private static volatile String updateVersion = "", updateSha = "";
    private static volatile int updateSize, updateTotal, updateReceived;
    private static volatile long updateChangedAt;
    private static boolean updateRequested;

    record UpdateStatus(UpdateState state, String version, float progress, long changedAt) {}

    static UpdateStatus updateStatus() {
        int total = updateTotal;
        float progress = total <= 0 ? 0f : Math.min(1f, (float) updateReceived / total);
        return new UpdateStatus(updateState, updateVersion, progress, updateChangedAt);
    }

    /** 打开 ECOS 菜单时调用：服务端已通知有新版，才真正请求 jar。 */
    static void requestUpdateIfAvailable() {
        if (updateRequested || updateVersion.isBlank()
                || (updateState != UpdateState.AVAILABLE && updateState != UpdateState.FAILED)) return;
        updateRequested = true;
        updateState = UpdateState.DOWNLOADING;
        updateReceived = 0;
        updateChangedAt = System.nanoTime();
        JsonObject request = new JsonObject();
        request.addProperty("t", "MOD_UPDATE_REQUEST");
        request.addProperty("version", updateVersion);
        send(request);
    }

    @SubscribeEvent
    public static void login(ClientPlayerNetworkEvent.LoggingIn event) {
        resetSession();
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        resetSession();
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.getConnection() == null) return;
        if(chunks!=null&&System.nanoTime()-lastChunk>15_000_000_000L){
            chunks=null;transfer=null;EcosHud.syncAbort();say("界面定义同步超时，保留原定义");
        }
        long now = System.nanoTime();
        if(modChunks!=null&&now-lastModChunk>15_000_000_000L){
            modChunks=null;modTransfer=null;
            if(updateState==UpdateState.DOWNLOADING){updateState=UpdateState.AVAILABLE;updateRequested=false;}
        }
        if(updateState==UpdateState.DOWNLOADING&&updateReceived==0&&now-updateChangedAt>10_000_000_000L){
            updateState=UpdateState.FAILED;updateRequested=false;updateChangedAt=now;
        }
        if (!helloSent) {
            if (++ticks >= 40) sendHello();
        } else if (!helloOk && ++helloWait >= 100 && helloRetries < 3) {
            helloRetries++;
            helloWait = 0;
            sendHello();
        }
    }

    private static void resetSession() {
        helloSent = false;
        helloOk = false;
        allowed = false;
        failed = false;
        ticks = 0;
        helloWait = 0;
        helloRetries = 0;
        transfer = null;
        chunks = null;
        pendingVersion = null;
        pendingSequence = null;
        pendingPublicationDate = null;
        modTransfer = null; modVersion = null; modSha = null; modChunks = null; modSize = 0;
        updateState = UpdateState.NONE; updateVersion = ""; updateSha = "";
        updateSize = 0; updateTotal = 0; updateReceived = 0; updateRequested = false;
        EcosHud.clear(); EcosMusic.clear(); DistrictOverlay.clear();
    }

    private static void sendHello() {
        var server=Minecraft.getInstance().getCurrentServer();
        String address=server==null?"local":server.ip.trim().toLowerCase(java.util.Locale.ROOT);
        UiCache.selectServer(address);MusicHistory.select(address);
        helloSent = true;
        JsonObject o = new JsonObject();
        o.addProperty("t", "HELLO");
        o.addProperty("protocol", EcosUi.PROTOCOL);
        o.addProperty("uiVersion", UiCache.version());
        o.addProperty("mod", EcosUi.VERSION);
        o.addProperty("hud", true);
        o.addProperty("workspace", true);
        o.addProperty("music", true);
        o.addProperty("musicHistory",true);
        o.addProperty("definitionAck",true);
        o.addProperty("menuSearch", true);
        o.addProperty("adminToast", true);
        o.addProperty("districtEditor", true);
        o.addProperty("workspaceUi", true);
        send(o);
        LOG.info("ECOS UI HELLO sent, cached uiVersion={}", UiCache.version());
    }

    public static void handle(String json) {
        try {
            JsonObject o = JsonParser.parseString(json).getAsJsonObject();
            String type = o.has("t") ? o.get("t").getAsString() : "";
            switch (type) {
                case "HELLO_OK" -> onHelloOk(o);
                case "DEF_BEGIN" -> onDefBegin(o);
                case "DEF_CHUNK" -> onDefChunk(o);
                case "DEF_END" -> onDefEnd(o);
                case "MOD_UPDATE_AVAILABLE" -> onModUpdateAvailable(o);
                case "MOD_UPDATE" -> onModUpdate(o);
                case "MOD_CHUNK" -> onModChunk(o);
                case "MOD_UPDATE_END" -> onModUpdateEnd(o);
                case "SCREEN" -> onScreen(o);
                case "CLOSE" -> onClose();
                case "HUD_STATE" -> { if(active()) EcosHud.state(o); }
                case "HUD_EVENT" -> { if(active()) EcosHud.event(o); }
                case "HUD_CLEAR" -> EcosHud.clear();
                case "DISTRICT_DRAFT" -> {if(active())DistrictOverlay.accept(o);}
                case "MUSIC_STATE" -> { if(active()) EcosMusic.accept(o); }
                case "TICKER" -> {if(Minecraft.getInstance().screen instanceof EcosUiScreen screen)screen.ticker(UiDocument.array(o,"ticker"));}
                case "SEARCH_STATUS" -> {
                    if(Minecraft.getInstance().screen instanceof EcosUiScreen screen)
                        screen.searchStatus(UiDocument.string(o,"message",""),UiDocument.flag(o,"busy",false));
                }
                default -> { }
            }
        } catch (Throwable t) {
            LOG.warn("处理服务端 UI 包失败", t);
            reportFailure(t);
        }
    }

    private static void onHelloOk(JsonObject o) {
        helloOk = true;
        String mode = o.has("mode") ? o.get("mode").getAsString() : "plugin";
        int protocol = o.has("protocol") ? o.get("protocol").getAsInt() : 0;
        allowed = !failed && "auto".equals(mode) && protocol == EcosUi.PROTOCOL;
        if(allowed&&UiCache.version().equals(UiDocument.string(o,"uiVersion",""))&&!UiCache.version().isBlank()){
            UiCache.save(UiCache.version(),UiCache.definition(),UiDocument.string(o,"revision",""),UiDocument.string(o,"publicationDate",""));
            EcosHud.reload();
            if(Minecraft.getInstance().screen instanceof EcosUiScreen screen)screen.reloadDefinition();
        }
        if (o.has("error")) say(o.get("error").getAsString());
        if (!allowed) { EcosHud.clear(); EcosMusic.clear(); DistrictOverlay.clear(); closeScreen(); }
        LOG.info("ECOS UI mode={} allowed={} uiVersion={}", mode, allowed,
                o.has("uiVersion") ? o.get("uiVersion").getAsString() : "?");
    }

    private static void onDefBegin(JsonObject o) {
        transfer = o.has("transfer") ? o.get("transfer").getAsString() : null;
        pendingVersion = o.has("version") ? o.get("version").getAsString() : "";
        pendingSequence=UiDocument.string(o,"revision","");
        pendingPublicationDate=UiDocument.string(o,"publicationDate","");
        int total = o.has("total") ? o.get("total").getAsInt() : 0;
        chunks = allowed && total > 0 && total <= 64 ? new String[total] : null;
        expectedChars=UiDocument.integer(o,"encodedLength",0,0,700000);
        lastChunk=System.nanoTime();
        if(chunks!=null) EcosHud.syncBegin(expectedChars>0?expectedChars:total);
        else EcosHud.syncAbort();
    }

    private static void onDefChunk(JsonObject o) {
        if (!allowed || chunks == null || transfer == null) return;
        if (!transfer.equals(o.has("transfer") ? o.get("transfer").getAsString() : "")) return;
        int i = o.has("i") ? o.get("i").getAsInt() : -1;
        if (i < 0 || i >= chunks.length) return;
        String data = o.has("data") ? o.get("data").getAsString() : "";
        if (data.length() > 12000) throw new IllegalArgumentException("UI chunk too large");
        chunks[i] = data;lastChunk=System.nanoTime();
        int count=0;
        for(String part:chunks) if(part!=null) count+=expectedChars>0?part.length():1;
        EcosHud.syncChunk(count);
    }

    private static void onDefEnd(JsonObject o) {
        if (!allowed || chunks == null || transfer == null) return;
        if (!transfer.equals(o.has("transfer") ? o.get("transfer").getAsString() : "")) return;
        StringBuilder sb = new StringBuilder();
        for (String chunk : chunks) {
            if (chunk == null) {
                LOG.warn("ECOS UI 定义缺块，放弃本次更新");
                chunks = null;
                transfer = null;
                EcosHud.syncAbort();
                return;
            }
            sb.append(chunk);
        }
        try {
            byte[] bytes = Base64.getDecoder().decode(sb.toString());
            if (bytes.length > 500_000) throw new IllegalArgumentException("UI definition too large");
            String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes), 0, 8);
            if (!actual.equals(pendingVersion) && !"default".equals(pendingVersion))
                throw new IllegalArgumentException("UI definition hash mismatch");
            JsonObject def = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            int schema = def.has("schema") ? def.get("schema").getAsInt() : 1;
            if (schema < 1 || schema > 2) throw new IllegalArgumentException("Unsupported UI schema " + schema);
            new UiDocument(def);
            UiCache.save(pendingVersion, def, pendingSequence, pendingPublicationDate);
            EcosHud.reload();
            EcosHud.syncDone();
            JsonObject ack=new JsonObject();ack.addProperty("t","DEF_APPLIED");ack.addProperty("version",pendingVersion);send(ack);
            LOG.info("ECOS UI 定义已更新到版本 {}", pendingVersion);
            Minecraft mc = Minecraft.getInstance();
            if (mc.screen instanceof EcosUiScreen screen) screen.reloadDefinition();
        } catch (Throwable t) {
            LOG.warn("ECOS UI 定义解析失败", t);
            reportFailure(t);
        } finally {
            chunks = null;
            transfer = null;
        }
    }

    private static void onModUpdateAvailable(JsonObject o) {
        String version = UiDocument.string(o, "version", "");
        String sha = UiDocument.string(o, "sha256", "");
        int size = UiDocument.integer(o, "size", 0, 1, 5_000_000);
        int total = UiDocument.integer(o, "total", 0, 0, 64);
        if (!version.matches("[0-9A-Za-z._-]{1,40}") || !sha.matches("[0-9a-fA-F]{64}") || total <= 0) {
            return;
        }
        updateVersion = version;
        updateSha = sha;
        updateSize = size;
        updateTotal = total;
        updateReceived = 0;
        updateChangedAt = System.nanoTime();
        updateRequested = false;
        updateState = ModUpdater.isStaged(version) ? UpdateState.DONE : UpdateState.AVAILABLE;
        if (updateState == UpdateState.DONE) {
            ModUpdater.ensureScheduled(version);
        }
        LOG.info("ECOS UI 服务端可用更新 {} → {}（打开菜单后下载）", EcosUi.VERSION, version);
        if (Minecraft.getInstance().screen instanceof EcosUiScreen) {
            requestUpdateIfAvailable();
        }
    }

    private static void onModUpdate(JsonObject o) {
        String transfer = UiDocument.string(o, "transfer", "");
        String version = UiDocument.string(o, "version", "");
        String sha = UiDocument.string(o, "sha256", "");
        int size = UiDocument.integer(o, "size", 0, 1, 5_000_000);
        int total = UiDocument.integer(o, "total", 0, 0, 64);
        if (!version.matches("[0-9A-Za-z._-]{1,40}") || !sha.matches("[0-9a-fA-F]{64}") || total <= 0) {
            modChunks = null;
            updateState = UpdateState.FAILED;
            return;
        }
        modTransfer = transfer;
        modVersion = version;
        modSha = sha;
        modSize = size;
        modChunks = new String[total];
        lastModChunk = System.nanoTime();
        updateVersion = version;
        updateSha = sha;
        updateSize = size;
        updateTotal = total;
        updateReceived = 0;
        updateRequested = true;
        updateState = UpdateState.DOWNLOADING;
        updateChangedAt = System.nanoTime();
        LOG.info("ECOS UI 收到客户端更新 {}{} ({}B, {} chunks)", EcosUi.VERSION,
                version.compareTo(EcosUi.VERSION) == 0 ? "" : " → " + version, size, total);
    }

    private static void onModChunk(JsonObject o) {
        if (modChunks == null) return;
        if (!Objects.equals(modTransfer, UiDocument.string(o, "transfer", ""))) return;
        int index = UiDocument.integer(o, "i", -1, -1, 63);
        if (index < 0 || index >= modChunks.length) return;
        String data = UiDocument.string(o, "data", "");
        if (data.length() > 12000) return;
        modChunks[index] = data;
        lastModChunk = System.nanoTime();
        int received = 0;
        for (String chunk : modChunks) if (chunk != null) received++;
        updateReceived = received;
        updateState = UpdateState.DOWNLOADING;
        updateChangedAt = System.nanoTime();
    }

    private static void onModUpdateEnd(JsonObject o) {
        if (modChunks == null || !Objects.equals(modTransfer, UiDocument.string(o, "transfer", ""))) {
            return;
        }
        try {
            StringBuilder sb = new StringBuilder();
            for (String chunk : modChunks) {
                if (chunk == null) throw new IllegalStateException("客户端更新包缺块");
                sb.append(chunk);
            }
            byte[] bytes = Base64.getDecoder().decode(sb.toString());
            ModUpdater.stage(bytes, modVersion, modSha, modSize);
            updateState = UpdateState.DONE;
            updateChangedAt = System.nanoTime();
            say("ECOS UI " + modVersion + " 已下载，退出游戏后自动替换，下次启动生效");
            LOG.info("ECOS UI 更新 {} 已暂存，退出游戏后替换", modVersion);
        } catch (Throwable t) {
            updateState = UpdateState.FAILED;
            updateRequested = false;
            updateChangedAt = System.nanoTime();
            LOG.warn("ECOS UI 更新下载失败", t);
            say("ECOS UI 更新下载失败，请稍后重试");
        } finally {
            modChunks = null;
            modTransfer = null;
            modVersion = null;
            modSha = null;
        }
    }

    private static void onScreen(JsonObject o) {
        if (!allowed || failed) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof EcosUiScreen screen) {
            screen.update(o);
        } else {
            mc.setScreen(new EcosUiScreen(o));
        }
    }

    private static void onClose() {
        if (Minecraft.getInstance().screen instanceof EcosUiScreen) closeScreen();
    }

    private static void closeScreen() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof EcosUiScreen) mc.setScreen(null);
    }

    static boolean active() { return allowed && !failed; }

    public static void sendAction(String action, String raw) {
        if (!allowed || failed) return;
        JsonObject o = new JsonObject();
        o.addProperty("t", "ACTION");
        o.addProperty("action", action == null ? "" : action);
        o.addProperty("raw", raw == null ? "" : raw);
        send(o);
    }

    public static void reportFailure(Throwable t) {
        if (failed) return;
        failed = true;
        allowed = false;
        EcosHud.clear(); EcosMusic.clear(); DistrictOverlay.clear();
        JsonObject o = new JsonObject();
        o.addProperty("t", "FAILED");
        o.addProperty("reason", String.valueOf(t).substring(0, Math.min(120, String.valueOf(t).length())));
        send(o);
        closeScreen();
        say("客户端界面出错，已回退到服务端箱子界面");
    }

    private static void send(JsonObject o) {
        try {
            if (Minecraft.getInstance().getConnection() == null) return;
            PacketDistributor.sendToServer(new UiPayload(GSON.toJson(o)));
        } catch (Throwable t) {
            LOG.warn("发送 ECOS UI 包失败", t);
        }
    }

    private static void say(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.literal("§8[ECOS] §7" + text), false);
    }

    private UiClient() {
    }
}
