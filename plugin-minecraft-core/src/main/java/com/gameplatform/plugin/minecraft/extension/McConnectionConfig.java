package com.gameplatform.plugin.minecraft.extension;

import com.gameplatform.api.extension.AbstractExtension;
import com.gameplatform.plugin.extension.ExtensionModel;
import com.gameplatform.plugin.extension.Strategy;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 实例 RCON 连接配置资源（SHARED 策略）。
 *
 * <p>name 约定 {@code instance-{instanceId}}，与 7DTD 插件保持一致。
 * <b>password 只写不读</b>：对外 API 仅返回 {@code hasRconPassword} 标记，
 * 任何 Controller 都不得把 {@link Spec#getPassword()} 序列化给前端。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@ExtensionModel(strategy = Strategy.SHARED)
public class McConnectionConfig extends AbstractExtension<McConnectionConfig.Spec> {

    /** 资源 name 约定 */
    public static String resourceName(long instanceId) {
        return "instance-" + instanceId;
    }

    /**
     * 连接配置业务数据。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Spec {
        private Long instanceId;
        /** RCON 主机（容器内网地址 / 宿主可达地址） */
        private String host;
        /** RCON 端口，默认 25575 */
        private Integer port;
        /** RCON 密码（只写不读） */
        private String password;
        /** 可选：RCON 显示名（前端表单保留字段） */
        private String rconName;
        /** 可选：Query 端口（当前仅保存，未启用 Query 探测） */
        private Integer queryPort;
        /** 可选：是否启用 Query（当前仅保存） */
        private Boolean enableQuery;
        /** 最近保存时间（epoch millis） */
        private Long updatedAt;

        public boolean hasPassword() {
            return password != null && !password.isBlank();
        }
    }
}
