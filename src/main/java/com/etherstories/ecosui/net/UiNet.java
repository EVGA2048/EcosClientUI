package com.etherstories.ecosui.net;

import com.etherstories.ecosui.EcosUi;
import com.etherstories.ecosui.client.UiClient;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

@EventBusSubscriber(modid = EcosUi.MODID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class UiNet {
    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(String.valueOf(EcosUi.PROTOCOL)).optional();
        // 同一个 TYPE 只能注册一次（NeoForge 按协议而不是方向去重），
        // 因此用 bidirectional；实际只有客户端会处理收到的包。
        registrar.playBidirectional(UiPayload.TYPE, UiPayload.STREAM_CODEC,
                (payload, ctx) -> ctx.enqueueWork(() -> UiClient.handle(payload.json())));
    }

    private UiNet() {
    }
}
