package com.etherstories.ecosui;

import net.neoforged.fml.common.Mod;

/**
 * ECOS 客户端 UI：只负责渲染服务端下发的界面定义。
 * 服务端没有安装本模组也能正常工作；没装本模组的玩家继续用插件箱子界面。
 */
@Mod(EcosUi.MODID)
public final class EcosUi {
    public static final String MODID = "ecos_ui";
    public static final String VERSION = "0.9.12";
    public static final int PROTOCOL = 1;

    public EcosUi() {
        // 网络处理器由 UiNet 上的 @EventBusSubscriber 自动注册。
    }
}
