package com.gameplatform.plugin.minecraft;

import lombok.extern.slf4j.Slf4j;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

/**
 * 我的世界（Minecraft）游戏服务器增强插件主类。
 *
 * <p>PF4J 入口，仅负责生命周期日志；业务能力由 Spring 子容器内的
 * {@code @Component} 与 {@link MinecraftExtension} 提供。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
public class MinecraftPlugin extends Plugin {

    public MinecraftPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }

    @Override
    public void start() {
        log.info("Minecraft 插件启动中... pluginId={}, version={}",
                wrapper.getPluginId(), wrapper.getDescriptor().getVersion());
    }

    @Override
    public void stop() {
        log.info("Minecraft 插件已停止");
    }

    @Override
    public void delete() {
        log.info("Minecraft 插件卸载中...");
        super.delete();
    }
}
