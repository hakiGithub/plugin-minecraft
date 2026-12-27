package com.gameplatform.plugin.minecraft.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.minecraft.MinecraftConstants;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.minecraft.service.MinecraftSettingsService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 服务器配置（server.properties）控制器。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(MinecraftConstants.API_PREFIX + "/instances/{instanceId}/settings")
@RequiredArgsConstructor
public class MinecraftSettingsController {

    private final MinecraftSettingsService settingsService;

    @GetMapping("/server-properties")
    public Result<McDtos.ServerPropertiesState> get(@PathVariable long instanceId) {
        return Result.success(settingsService.getState(instanceId));
    }

    @PutMapping("/server-properties")
    public Result<McDtos.SavePropertiesResult> save(@PathVariable long instanceId,
                                                    @RequestBody McDtos.SavePropertiesRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        boolean confirm = Boolean.TRUE.equals(request.getConfirmHighRisk());
        return Result.success(settingsService.save(instanceId, request.getChanges(), confirm));
    }
}
