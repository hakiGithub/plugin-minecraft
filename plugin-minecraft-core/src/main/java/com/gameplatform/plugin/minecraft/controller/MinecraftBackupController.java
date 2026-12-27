package com.gameplatform.plugin.minecraft.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.minecraft.MinecraftConstants;
import com.gameplatform.plugin.minecraft.dto.McDtos;
import com.gameplatform.plugin.minecraft.service.MinecraftBackupService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 备份控制器。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(MinecraftConstants.API_PREFIX + "/instances/{instanceId}/backups")
@RequiredArgsConstructor
public class MinecraftBackupController {

    private final MinecraftBackupService backupService;

    @GetMapping
    public Result<List<McDtos.BackupEntry>> list(@PathVariable long instanceId) {
        return Result.success(backupService.list(instanceId));
    }

    @PostMapping
    public Result<McDtos.BackupEntry> create(@PathVariable long instanceId,
                                             @RequestBody(required = false) McDtos.CreateBackupRequest request) {
        return Result.success(backupService.createBackup(instanceId, request));
    }

    @PostMapping("/{backupId}/restore")
    public Result<McDtos.BackupEntry> restore(@PathVariable long instanceId, @PathVariable String backupId) {
        return Result.success(backupService.restore(instanceId, backupId));
    }

    @DeleteMapping("/{backupId}")
    public Result<Void> delete(@PathVariable long instanceId, @PathVariable String backupId) {
        backupService.delete(instanceId, backupId);
        return Result.success();
    }

    @GetMapping("/{backupId}/download")
    public ResponseEntity<byte[]> download(@PathVariable long instanceId, @PathVariable String backupId) {
        MinecraftBackupService.Download download = backupService.download(instanceId, backupId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(download.fileName(), StandardCharsets.UTF_8).build());
        headers.setContentLength(download.content().length);
        return ResponseEntity.ok().headers(headers).body(download.content());
    }
}
