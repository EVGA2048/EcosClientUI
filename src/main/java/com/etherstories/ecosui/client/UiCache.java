package com.etherstories.ecosui.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.neoforged.fml.loading.FMLPaths;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 客户端 UI 定义缓存。
 * 服务端 ui.json 的内容哈希作为版本；进服时只上传版本，服务端发现不一致才下发完整定义。
 */
public final class UiCache {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FMLPaths.CONFIGDIR.get().resolve("ecos-ui-cache.json");

    private static String version = "";
    private static JsonObject definition = new JsonObject();

    static {
        load();
    }

    public static synchronized String version() {
        return version;
    }

    public static synchronized JsonObject definition() {
        return definition;
    }

    public static synchronized void save(String newVersion, JsonObject def) {
        version = newVersion == null ? "" : newVersion;
        definition = def == null ? new JsonObject() : def;
        JsonObject root = new JsonObject();
        root.addProperty("version", version);
        root.add("definition", definition);
        try {
            Files.createDirectories(FILE.getParent());
            Path temp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
            Files.writeString(temp, GSON.toJson(root), StandardCharsets.UTF_8);
            try { Files.move(temp, FILE, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
            catch (java.nio.file.AtomicMoveNotSupportedException ex) { Files.move(temp, FILE, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
        } catch (Throwable ignored) {
        }
    }

    private static synchronized void load() {
        try {
            if (!Files.isRegularFile(FILE)) return;
            JsonObject root = JsonParser.parseString(Files.readString(FILE, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            version = root.has("version") ? root.get("version").getAsString() : "";
            if (root.has("definition") && root.get("definition").isJsonObject())
                definition = root.getAsJsonObject("definition");
        } catch (Throwable ignored) {
            version = "";
            definition = new JsonObject();
        }
    }

    private UiCache() {
    }
}
