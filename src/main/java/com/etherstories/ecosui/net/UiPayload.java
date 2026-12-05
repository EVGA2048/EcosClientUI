package com.etherstories.ecosui.net;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.nio.charset.StandardCharsets;

/**
 * 原始 JSON 包。
 * 不使用 STRING_UTF8 之类的带长度前缀的 codec：服务端是 Bukkit 插件消息，
 * 收到/发出的就是裸字节，两端必须保持同一格式。
 */
public record UiPayload(String json) implements CustomPacketPayload {
    // 必须与服务端插件通道完全一致：ecos:ui（不是模组 id ecos_ui）
    public static final Type<UiPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("ecos", "ui"));

    public static final StreamCodec<RegistryFriendlyByteBuf, UiPayload> STREAM_CODEC =
            StreamCodec.of(UiPayload::write, UiPayload::read);

    private static void write(RegistryFriendlyByteBuf buf, UiPayload payload) {
        buf.writeBytes(payload.json().getBytes(StandardCharsets.UTF_8));
    }

    private static UiPayload read(RegistryFriendlyByteBuf buf) {
        byte[] data = new byte[buf.readableBytes()];
        buf.readBytes(data);
        return new UiPayload(new String(data, StandardCharsets.UTF_8));
    }

    @Override
    public Type<UiPayload> type() {
        return TYPE;
    }
}
