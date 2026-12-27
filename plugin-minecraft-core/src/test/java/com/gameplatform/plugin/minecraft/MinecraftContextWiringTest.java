package com.gameplatform.plugin.minecraft;

import com.gameplatform.plugin.extension.ExtensionClient;
import com.gameplatform.plugin.minecraft.controller.MinecraftBackupController;
import com.gameplatform.plugin.minecraft.controller.MinecraftConsoleController;
import com.gameplatform.plugin.minecraft.controller.MinecraftExceptionHandler;
import com.gameplatform.plugin.minecraft.controller.MinecraftInfoController;
import com.gameplatform.plugin.minecraft.controller.MinecraftLogController;
import com.gameplatform.plugin.minecraft.controller.MinecraftPlayerController;
import com.gameplatform.plugin.minecraft.controller.MinecraftPluginCatalogController;
import com.gameplatform.plugin.minecraft.controller.MinecraftPluginController;
import com.gameplatform.plugin.minecraft.controller.MinecraftScheduleController;
import com.gameplatform.plugin.minecraft.controller.MinecraftSettingsController;
import com.gameplatform.plugin.minecraft.controller.MinecraftWorldController;
import com.gameplatform.plugin.minecraft.extension.MinecraftInstanceInfoProvider;
import com.gameplatform.plugin.minecraft.schedule.MinecraftBackupScheduleHandler;
import com.gameplatform.plugin.minecraft.schedule.MinecraftBroadcastScheduleHandler;
import com.gameplatform.plugin.minecraft.schedule.MinecraftCommandScheduleHandler;
import com.gameplatform.plugin.minecraft.schedule.MinecraftRestartScheduleHandler;
import com.gameplatform.plugin.minecraft.schedule.MinecraftSaveScheduleHandler;
import com.gameplatform.plugin.minecraft.service.McConfigService;
import com.gameplatform.plugin.minecraft.service.MinecraftBackupService;
import com.gameplatform.plugin.minecraft.service.MinecraftConsoleService;
import com.gameplatform.plugin.minecraft.service.MinecraftDashboardService;
import com.gameplatform.plugin.minecraft.service.MinecraftLogService;
import com.gameplatform.plugin.minecraft.service.MinecraftPlayerService;
import com.gameplatform.plugin.minecraft.service.MinecraftPluginService;
import com.gameplatform.plugin.minecraft.service.MinecraftRconService;
import com.gameplatform.plugin.minecraft.service.MinecraftScheduleService;
import com.gameplatform.plugin.minecraft.service.MinecraftSettingsService;
import com.gameplatform.plugin.minecraft.service.MinecraftWorldService;
import com.gameplatform.plugin.minecraft.service.ModrinthClient;
import com.gameplatform.plugin.schedule.ScheduledTaskHandler;
import com.gameplatform.plugin.schedule.ScheduleService;
import com.gameplatform.plugin.service.InstanceFileService;
import com.gameplatform.plugin.service.InstanceQueryService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Spring 子容器装配冒烟测试。
 *
 * <p>平台子容器 bean 创建失败是静默的（gotcha §16：插件状态 STARTED 但 API 全 500）。
 * 这里用 mock 的宿主服务手动注册全部 {@code @Service/@Component/@RestController}，
 * 验证构造注入无歧义、无缺失依赖、无循环依赖。
 */
@DisplayName("Spring 子容器装配冒烟")
class MinecraftContextWiringTest {

    @Test
    @DisplayName("全部业务 bean / Controller / Handler 可成功装配")
    void contextWiresAllBeans() {
        AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext();
        try {
            ctx.registerBean(ExtensionClient.class, () -> mock(ExtensionClient.class));
            ctx.registerBean(InstanceQueryService.class, () -> mock(InstanceQueryService.class));
            ctx.registerBean(InstanceFileService.class, () -> mock(InstanceFileService.class));
            ctx.registerBean(ScheduleService.class, () -> mock(ScheduleService.class));

            ctx.register(
                    McConfigService.class,
                    MinecraftRconService.class,
                    MinecraftConsoleService.class,
                    MinecraftPlayerService.class,
                    MinecraftWorldService.class,
                    MinecraftBackupService.class,
                    MinecraftPluginService.class,
                    ModrinthClient.class,
                    MinecraftSettingsService.class,
                    MinecraftLogService.class,
                    MinecraftDashboardService.class,
                    MinecraftScheduleService.class,
                    MinecraftInstanceInfoProvider.class,
                    MinecraftRestartScheduleHandler.class,
                    MinecraftCommandScheduleHandler.class,
                    MinecraftBroadcastScheduleHandler.class,
                    MinecraftSaveScheduleHandler.class,
                    MinecraftBackupScheduleHandler.class,
                    MinecraftInfoController.class,
                    MinecraftConsoleController.class,
                    MinecraftPlayerController.class,
                    MinecraftWorldController.class,
                    MinecraftPluginController.class,
                    MinecraftPluginCatalogController.class,
                    MinecraftSettingsController.class,
                    MinecraftLogController.class,
                    MinecraftBackupController.class,
                    MinecraftScheduleController.class,
                    MinecraftExceptionHandler.class);
            ctx.refresh();

            assertThat(ctx.getBeansOfType(MinecraftPlayerService.class)).hasSize(1);
            assertThat(ctx.getBeansOfType(MinecraftBackupService.class)).hasSize(1);
            assertThat(ctx.getBeansOfType(ScheduledTaskHandler.class)).hasSize(5);
            assertThat(ctx.getBeansOfType(MinecraftInstanceInfoProvider.class)).hasSize(1);
            assertThat(ctx.getBeansOfType(MinecraftInfoController.class)).hasSize(1);
            assertThat(ctx.getBean(MinecraftScheduleController.class)).isNotNull();
        } finally {
            ctx.close();
        }
    }
}
