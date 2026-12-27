package com.gameplatform.plugin.minecraft.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.minecraft.MinecraftConstants;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.minecraft.service.MinecraftPluginService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 插件 / 模组管理控制器（实例维度）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(MinecraftConstants.API_PREFIX + "/instances/{instanceId}/plugins")
@RequiredArgsConstructor
public class MinecraftPluginController {

    private final MinecraftPluginService pluginService;

    @GetMapping
    public Result<List<McDtos.InstalledPlugin>> list(@PathVariable long instanceId,
                                                     @RequestParam(required = false, defaultValue = "plugin") String kind) {
        return Result.success(pluginService.listInstalled(instanceId, kind));
    }

    @PostMapping("/install")
    public Result<McDtos.InstalledPlugin> install(@PathVariable long instanceId,
                                                  @RequestBody McDtos.PluginInstallRequest request) {
        return Result.success(pluginService.install(instanceId, request));
    }

    @PostMapping("/install-upload")
    public Result<McDtos.InstalledPlugin> installUpload(@PathVariable long instanceId,
                                                        @RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("上传文件为空");
        }
        try {
            return Result.success(pluginService.installUpload(instanceId, file.getOriginalFilename(), file.getBytes()));
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("上传安装失败: " + e.getMessage(), e);
        }
    }

    @PostMapping("/{fileName}/enable")
    public Result<Void> enable(@PathVariable long instanceId, @PathVariable String fileName) {
        pluginService.enable(instanceId, fileName);
        return Result.success();
    }

    @PostMapping("/{fileName}/disable")
    public Result<Void> disable(@PathVariable long instanceId, @PathVariable String fileName) {
        pluginService.disable(instanceId, fileName);
        return Result.success();
    }

    @DeleteMapping("/{fileName}")
    public Result<Void> delete(@PathVariable long instanceId, @PathVariable String fileName) {
        pluginService.delete(instanceId, fileName);
        return Result.success();
    }

    @GetMapping("/loaded")
    public Result<McDtos.LoadedPlugins> loaded(@PathVariable long instanceId) {
        return Result.success(pluginService.loadedPlugins(instanceId));
    }
}
