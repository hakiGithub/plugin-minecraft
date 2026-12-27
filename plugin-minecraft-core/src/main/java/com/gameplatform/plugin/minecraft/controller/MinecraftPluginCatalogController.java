package com.gameplatform.plugin.minecraft.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.minecraft.MinecraftConstants;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.minecraft.service.MinecraftPluginService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Modrinth 目录代理控制器（非实例维度）：搜索 + 版本列表。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(MinecraftConstants.API_PREFIX + "/plugins")
@RequiredArgsConstructor
public class MinecraftPluginCatalogController {

    private final MinecraftPluginService pluginService;

    @GetMapping("/search")
    public Result<McDtos.ModrinthSearchResult> search(@RequestParam(required = false, defaultValue = "") String query,
                                                      @RequestParam(required = false) String gameVersion,
                                                      @RequestParam(required = false) String loader,
                                                      @RequestParam(required = false, defaultValue = "20") int limit,
                                                      @RequestParam(required = false, defaultValue = "0") int offset,
                                                      @RequestParam(required = false) String projectType) {
        return Result.success(pluginService.searchModrinth(query, gameVersion, loader, projectType, limit, offset));
    }

    @GetMapping("/versions/{slugOrId}")
    public Result<List<McDtos.ModrinthVersion>> versions(@PathVariable String slugOrId,
                                                         @RequestParam(required = false) String gameVersion,
                                                         @RequestParam(required = false) String loader) {
        return Result.success(pluginService.listModrinthVersions(slugOrId, gameVersion, loader));
    }
}
