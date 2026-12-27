package com.gameplatform.plugin.minecraft.extension;

import com.gameplatform.plugin.extension.InstanceDynamicInfo;
import com.gameplatform.plugin.extension.InstanceInfoProvider;
import com.gameplatform.plugin.minecraft.service.McConfigService;
import com.gameplatform.plugin.minecraft.service.MinecraftListParser;
import com.gameplatform.plugin.minecraft.service.MinecraftRconService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 向平台供给 Minecraft 实例的动态信息（ADR-0017）。
 *
 * <p><b>失败一律返回 null（未知），绝不返回 0</b>：RCON 不可达、未配置密码、
 * {@code list} 输出无法解析（三代格式之外的变体）都视为本次不可知，
 * 由主应用降级处理；返回 0 会让用户误以为"服务器正常但没人在线"（调研 §0.2 判断五 / R5）。
 *
 * <p>宿主查询预算约 3s，这里把连接 / 命令超时收紧到 1.5s / 1.8s。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MinecraftInstanceInfoProvider implements InstanceInfoProvider {

    private static final int CONNECT_TIMEOUT_MS = 1500;
    private static final int COMMAND_TIMEOUT_MS = 1800;

    private final McConfigService configService;
    private final MinecraftRconService rconService;

    @Override
    public InstanceDynamicInfo getInstanceInfo(long instanceId) {
        try {
            McConfigService.RconTarget target = configService.resolve(instanceId);
            if (!target.hasPassword()) {
                return null;
            }
            MinecraftListParser.PlayerList parsed = rconService.listPlayers(
                    target.host(), target.port(), target.password(), CONNECT_TIMEOUT_MS, COMMAND_TIMEOUT_MS);
            if (parsed == null || parsed.online() == null) {
                log.debug("实例 {} 的 list 输出无法解析，动态信息降级为未知", instanceId);
                return null;
            }
            Map<String, Object> extras = new LinkedHashMap<>();
            extras.put("rconConnected", Boolean.TRUE);
            extras.put("source", "rcon");
            return new InstanceDynamicInfo(parsed.online(), parsed.max(), extras);
        } catch (Exception e) {
            log.debug("实例 {} 动态信息不可用: {}", instanceId, e.getMessage());
            return null;
        }
    }
}
