package com.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;

import com.app.common.configs.SQLiteConfig;
import com.app.common.definitions.AppConstants;
import com.app.common.helpers.SpringContextHolder;
import com.app.common.helpers.ViewLoader;
import com.app.common.modules.device.services.DeviceListState;
import com.app.common.modules.theme.ThemeManager;
import com.app.common.services.AppConfigService;
import com.app.guest.controllers.GuestDashboardController;

import javafx.collections.FXCollections;

class StartupOptimizationTest {

    @BeforeEach
    void resetTheme() {
        ReflectionTestUtils.setField(ThemeManager.class, "currentTheme", AppConstants.THEME_LIGHT);
    }

    @AfterEach
    void clearSpringContext() {
        ReflectionTestUtils.setField(SpringContextHolder.class, "context", null);
    }

    @Test
    void flywayMigrationIsDeferredUntilMainAppStartsIt() {
        Flyway flyway = mock(Flyway.class);

        new SQLiteConfig().flywayMigrationStrategy().migrate(flyway);

        verifyNoInteractions(flyway);
    }

    @Test
    void savedThemeLoadsOnceThenUsesRuntimeCache() {
        ApplicationContext context = mock(ApplicationContext.class);
        AppConfigService configService = mock(AppConfigService.class);
        when(context.getBean(AppConfigService.class)).thenReturn(configService);
        when(configService.getConfigValue(AppConstants.KEY_THEME)).thenReturn(AppConstants.THEME_DARK);
        SpringContextHolder.setContext(context);

        ThemeManager.loadSavedTheme();

        assertEquals(AppConstants.THEME_DARK, ThemeManager.getTheme());
        assertEquals(AppConstants.THEME_DARK, ThemeManager.getTheme());
        verify(configService, times(1)).getConfigValue(AppConstants.KEY_THEME);
    }

    @Test
    void guestDashboardDoesNotLoadSavedDevicesBeforeUiShows() {
        DeviceListState deviceListState = mock(DeviceListState.class);
        when(deviceListState.getDeviceFxItems()).thenReturn(FXCollections.observableArrayList());
        GuestDashboardController controller = new GuestDashboardController(mock(ViewLoader.class), deviceListState);

        controller.initialize();

        verify(deviceListState, never()).loadSavedDevicesIfNeeded();
    }
}
