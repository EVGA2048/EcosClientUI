package com.etherstories.ecosui.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;

/**
 * 声明式界面渲染器。界面结构完全来自服务端 SCREEN 包；
 * 主题/尺寸来自版本化的服务端 ui.json 缓存。
 */
public final class EcosUiScreen extends Screen {

    private JsonObject model;
    private Theme theme;
    private final List<Zone> zones = new ArrayList<>();
    private double scroll;
    private int contentHeight;
    private String pageId = "";

    public EcosUiScreen(JsonObject model) {
        super(Component.literal("ECOS"));
        this.model = model;
        this.theme = Theme.from(UiCache.definition());
        this.pageId = str(model, "page");
    }

    public void update(JsonObject next) {
        if (next == null) return;
        String nextPage = str(next, "page");
        if (!nextPage.equals(pageId)) {
            pageId = nextPage;
            scroll = 0;
        }
        this.model = next;
    }

    public void reloadDefinition() {
        this.theme = Theme.from(UiCache.definition());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        this.renderBackground(g, mouseX, mouseY, partialTick);
        zones.clear();

        int w = Math.max(280, Math.min(this.width - 40, theme.maxWidth));
        int h = Math.max(220, Math.min(this.height - 40, theme.maxHeight));
        int x = (this.width - w) / 2;
        int y = (this.height - h) / 2;

        g.fill(x + 5, y + 7, x + w + 5, y + h + 7, 0x66000000);
        g.fill(x, y, x + w, y + h, theme.panel);
        g.fill(x, y, x + w, y + 3, theme.accent);
        g.fill(x, y + h - 1, x + w, y + h, theme.panel2);
        g.fill(x, y, x + 1, y + h, theme.panel2);
        g.fill(x + w - 1, y, x + w, y + h, theme.panel2);

        // 标题
        g.pose().pushPose();
        g.pose().scale(1.35f, 1.35f, 1f);
        g.drawString(this.font, truncate(str(model, "title"), (int) ((w - 80) / 1.35f)),
                (int) ((x + 20) / 1.35f), (int) ((y + 15) / 1.35f), theme.text, false);
        g.pose().popPose();

        String subtitle = str(model, "subtitle");
        if (!subtitle.isBlank())
            g.drawString(this.font, truncate(subtitle, w - 80), x + 20, y + 42, theme.muted, false);

        // 关闭按钮
        int closeX = x + w - 30;
        int closeY = y + 16;
        boolean closeHover = inside(mouseX, mouseY, closeX - 4, closeY - 4, 22, 22);
        g.fill(closeX - 4, closeY - 4, closeX + 18, closeY + 18, closeHover ? theme.panel2 : theme.panel);
        g.drawString(this.font, "×", closeX + 2, closeY, closeHover ? theme.text : theme.muted, false);
        zones.add(new Zone(closeX - 4, closeY - 4, 22, 22, "$close", ""));

        // 页签
        int tabsY = y + 66;
        int tabsX = x + 20;
        JsonArray tabs = array(model, "tabs");
        for (JsonElement el : tabs) {
            if (!el.isJsonObject()) continue;
            JsonObject tab = el.getAsJsonObject();
            String label = truncate(str(tab, "label"), 90);
            boolean active = tab.has("active") && tab.get("active").getAsBoolean();
            int tw = this.font.width(label) + 22;
            if (tabsX + tw > x + w - 40) break;
            boolean hover = inside(mouseX, mouseY, tabsX, tabsY - 6, tw, 24);
            int bg = active ? theme.accent : (hover ? theme.panel2 : theme.panel2);
            g.fill(tabsX, tabsY - 6, tabsX + tw, tabsY + 18, bg);
            if (active) g.fill(tabsX, tabsY + 18, tabsX + tw, tabsY + 20, theme.accent2);
            g.drawString(this.font, label, tabsX + 11, tabsY, active ? 0xFFFFFFFF : theme.muted, false);
            zones.add(new Zone(tabsX, tabsY - 6, tw, 24, "tab:" + str(tab, "id"), ""));
            tabsX += tw + 6;
        }

        int contentTop = y + 96;
        int contentBottom = y + h - 14;
        int contentX = x + 20;
        int contentW = w - 40;
        int viewH = contentBottom - contentTop;

        // 收集并绘制滚动内容（裁剪到内容区）
        g.enableScissor(x + 1, contentTop, x + w - 1, contentBottom);
        Layout layout = layout(contentX, contentTop, contentTop + (int) scroll, contentW, mouseX, mouseY, g);
        g.disableScissor();
        contentHeight = layout.height;
        int maxScroll = Math.max(0, contentHeight - viewH);
        if (scroll > maxScroll) scroll = maxScroll;
        if (scroll < 0) scroll = 0;
        final int top = contentTop;
        final int bottom = contentBottom;
        zones.removeIf(z -> !"$close".equals(z.action) && !z.action.startsWith("tab:")
                && (z.y + z.h < top || z.y > bottom));

        if (maxScroll > 0) {
            int trackX = x + w - 10;
            int trackH = viewH;
            g.fill(trackX, contentTop, trackX + 3, contentTop + trackH, theme.panel2);
            int barH = Math.max(18, (int) (trackH * (viewH / (double) contentHeight)));
            int barY = contentTop + (int) ((trackH - barH) * (scroll / maxScroll));
            g.fill(trackX, barY, trackX + 3, barY + barH, theme.accent);
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    private Layout layout(int x, int baseY, int y, int width, int mouseX, int mouseY, GuiGraphics g) {
        int cursor = y;

        // 文本块
        JsonArray text = array(model, "text");
        for (JsonElement el : text) {
            if (!el.isJsonPrimitive()) continue;
            List<FormattedCharSequence> lines = this.font.split(Component.literal(el.getAsString()), width - 8);
            for (FormattedCharSequence line : lines) {
                if (cursor > -50) g.drawString(this.font, line, x, cursor, theme.muted, false);
                cursor += 11;
            }
            cursor += 4;
        }
        if (!text.isEmpty()) cursor += 6;

        // 按钮网格
        JsonArray buttons = array(model, "buttons");
        if (!buttons.isEmpty()) {
            int cols = width >= 480 ? 2 : 1;
            int gap = 10;
            int cellW = (width - gap * (cols - 1)) / cols;
            int cellH = 40;
            int i = 0;
            for (JsonElement el : buttons) {
                if (!el.isJsonObject()) continue;
                JsonObject b = el.getAsJsonObject();
                int col = i % cols;
                int row = i / cols;
                int bx = x + col * (cellW + gap);
                int by = cursor + row * (cellH + gap);
                boolean hover = inside(mouseX, mouseY, bx, by, cellW, cellH);
                int bg = hover ? mix(theme.panel2, theme.accent, 0.22) : theme.panel2;
                g.fill(bx, by, bx + cellW, by + cellH, bg);
                g.fill(bx, by, bx + 3, by + cellH, hover ? theme.accent2 : theme.accent);
                String label = truncate(str(b, "label"), cellW - 26);
                String hint = truncate(str(b, "hint"), cellW - 26);
                g.drawString(this.font, label, bx + 12, by + 8, theme.text, false);
                if (!hint.isBlank())
                    g.drawString(this.font, hint, bx + 12, by + 22, theme.muted, false);
                zones.add(new Zone(bx, by, cellW, cellH,
                        str(b, "action"), str(b, "raw")));
                i++;
            }
            int rows = (i + cols - 1) / cols;
            cursor += rows * (cellH + gap);
        }

        if (text.isEmpty() && buttons.isEmpty()) {
            g.drawString(this.font, "暂无内容", x, cursor + 10, theme.muted, false);
            cursor += 30;
        }
        return new Layout(cursor - baseY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);
        for (int i = zones.size() - 1; i >= 0; i--) {
            Zone z = zones.get(i);
            if (!inside(mouseX, mouseY, z.x, z.y, z.w, z.h)) continue;
            if ("$close".equals(z.action)) {
                onClose();
            } else if (!z.action.isBlank()) {
                UiClient.sendAction(z.action, z.raw);
            }
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        scroll -= scrollY * 26;
        return true;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private String truncate(String s, int maxWidth) {
        if (s == null) return "";
        return this.font.width(s) <= maxWidth ? s : this.font.plainSubstrByWidth(s, maxWidth - 6) + "…";
    }

    private static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    private static int mix(int a, int b, double t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int r = (int) (ar + (br - ar) * t);
        int g = (int) (ag + (bg - ag) * t);
        int bl = (int) (ab + (bb - ab) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    private static String str(JsonObject o, String key) {
        try {
            return o != null && o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
        } catch (Throwable t) {
            return "";
        }
    }

    private static JsonArray array(JsonObject o, String key) {
        try {
            return o != null && o.has(key) && o.get(key).isJsonArray()
                    ? o.getAsJsonArray(key) : new JsonArray();
        } catch (Throwable t) {
            return new JsonArray();
        }
    }

    private record Zone(int x, int y, int w, int h, String action, String raw) {}
    private record Layout(int height) {}

    private static final class Theme {
        int accent = 0xFF6C8CFF;
        int accent2 = 0xFF34D3B4;
        int panel = 0xFF121826;
        int panel2 = 0xFF0E1420;
        int text = 0xFFE7EDF7;
        int muted = 0xFF94A3B8;
        int maxWidth = 760;
        int maxHeight = 520;

        static Theme from(JsonObject def) {
            Theme t = new Theme();
            try {
                JsonObject theme = def.getAsJsonObject("theme");
                t.accent = color(theme, "accent", t.accent);
                t.accent2 = color(theme, "accent2", t.accent2);
                t.panel = color(theme, "panel", t.panel);
                t.panel2 = color(theme, "panel2", t.panel2);
                t.text = color(theme, "text", t.text);
                t.muted = color(theme, "muted", t.muted);
                JsonObject win = def.getAsJsonObject("window");
                if (win != null) {
                    if (win.has("maxWidth")) t.maxWidth = win.get("maxWidth").getAsInt();
                    if (win.has("maxHeight")) t.maxHeight = win.get("maxHeight").getAsInt();
                }
            } catch (Throwable ignored) {
            }
            return t;
        }

        private static int color(JsonObject o, String key, int def) {
            try {
                if (o == null || !o.has(key)) return def;
                String s = o.get(key).getAsString().replace("#", "").trim();
                return 0xFF000000 | Integer.parseInt(s, 16);
            } catch (Throwable t) {
                return def;
            }
        }
    }
}
