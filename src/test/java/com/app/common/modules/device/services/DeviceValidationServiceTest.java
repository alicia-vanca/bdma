package com.app.common.modules.device.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.app.common.definitions.AppConstants;
import com.app.common.models.ModelWhitelist;
import com.app.common.models.ModelWhitelistRule;
import com.app.common.modules.device.configs.DeviceMediaLayout;
import com.app.common.modules.device.dtos.DeviceSpec;
import com.app.common.modules.device.dtos.DeviceValidationResult;
import com.app.common.repositories.ModelWhitelistRepository;
import com.app.common.repositories.ValidatedDeviceRepository;

class DeviceValidationServiceTest {

    private static final String ADB_SERIAL = "adb-serial";
    private static final String HARDWARE_ID = "hardware-id";
    private static final String MODEL = "BWC";
    private static final String LEGACY_CONFIG = "/sdcard/DCIM/configs.cson";
    private static final String LEGACY_FOLDER = "/sdcard/Android/data/com.bodycamera.nettysocket";
    private static final String DCAM_FOLDER = "/sdcard/Android/data/com.dvid.dcam";
    private static final String DCAM_PACKAGE = "com.dvid.dcam";
    private static final String DCAM_CONFIG = DCAM_FOLDER + "/files/Config/dcam_config.cson";

    private AdbClient adbClient;
    private DeviceValidationService service;

    @BeforeEach
    void setUp() {
        adbClient = mock(AdbClient.class);
        ModelWhitelistRepository whitelistRepository = mock(ModelWhitelistRepository.class);
        ValidatedDeviceRepository validatedDeviceRepository = mock(ValidatedDeviceRepository.class);
        DeviceSpecMonitor deviceSpecMonitor = mock(DeviceSpecMonitor.class);
        DeviceMediaLayout mediaLayout = new DeviceMediaLayout(LEGACY_FOLDER, DCAM_FOLDER);
        service = new DeviceValidationService(
                adbClient,
                whitelistRepository,
                validatedDeviceRepository,
                deviceSpecMonitor,
                LEGACY_CONFIG,
                mediaLayout);

        when(adbClient.getProps(ADB_SERIAL)).thenReturn(Map.of(
                AppConstants.ADB_PROP_SERIAL, HARDWARE_ID,
                AppConstants.ADB_PROP_PRODUCT_MODEL, MODEL));
        when(whitelistRepository.findAllActiveWithRules()).thenReturn(List.of(
                new ModelWhitelist(
                        1L,
                        MODEL,
                        null,
                        true,
                        null,
                        List.of(new ModelWhitelistRule(
                                1L,
                                1L,
                                AppConstants.ADB_PROP_PRODUCT_MODEL,
                                MODEL)))));
        when(validatedDeviceRepository.findByCameraId(anyString())).thenReturn(Optional.empty());
        when(deviceSpecMonitor.getDeviceSpecInfo(HARDWARE_ID)).thenReturn(DeviceSpec.empty());
    }

    @Test
    void usesDcamDeviceIdWithoutCheckingLegacyAppOrConfig() {
        when(adbClient.isPackageInstalled(ADB_SERIAL, DCAM_PACKAGE)).thenReturn(true);
        when(adbClient.fileExists(ADB_SERIAL, DCAM_CONFIG)).thenReturn(true);
        when(adbClient.readTextFile(ADB_SERIAL, DCAM_CONFIG))
                .thenReturn("serial_number=\"36NCC090114\"");

        DeviceValidationResult result = service.validateConnectedDevice(ADB_SERIAL);

        assertTrue(result.isValid());
        assertEquals("36NCC090114", result.getCameraId());
        verify(adbClient, never()).fileExists(ADB_SERIAL, DCAM_FOLDER);
        verify(adbClient, never()).fileExists(ADB_SERIAL, LEGACY_FOLDER);
        verify(adbClient, never()).fileExists(ADB_SERIAL, LEGACY_CONFIG);
        verify(adbClient, never()).readTextFile(ADB_SERIAL, LEGACY_CONFIG);
    }

    @Test
    void validatesLegacyDeviceWhenDcamPackageIsMissing() {
        when(adbClient.isPackageInstalled(ADB_SERIAL, DCAM_PACKAGE)).thenReturn(false);
        when(adbClient.fileExists(ADB_SERIAL, LEGACY_FOLDER)).thenReturn(true);
        when(adbClient.fileExists(ADB_SERIAL, LEGACY_CONFIG)).thenReturn(true);
        when(adbClient.readTextFile(ADB_SERIAL, LEGACY_CONFIG))
                .thenReturn("account.user_id=\"LEGACY-001\"");

        DeviceValidationResult result = service.validateConnectedDevice(ADB_SERIAL);

        assertTrue(result.isValid());
        assertEquals("LEGACY-001", result.getCameraId());
        verify(adbClient, never()).fileExists(ADB_SERIAL, DCAM_FOLDER);
        verify(adbClient, never()).readTextFile(ADB_SERIAL, DCAM_CONFIG);
    }

    @Test
    void doesNotFallBackToLegacyConfigWhenDcamConfigIsMissing() {
        when(adbClient.isPackageInstalled(ADB_SERIAL, DCAM_PACKAGE)).thenReturn(true);
        when(adbClient.fileExists(ADB_SERIAL, DCAM_CONFIG)).thenReturn(false);

        DeviceValidationResult result = service.validateConnectedDevice(ADB_SERIAL);

        assertFalse(result.isValid());
        assertTrue(result.getMessage().contains(DCAM_CONFIG));
        verify(adbClient, never()).fileExists(ADB_SERIAL, DCAM_FOLDER);
        verify(adbClient, never()).fileExists(ADB_SERIAL, LEGACY_FOLDER);
        verify(adbClient, never()).fileExists(ADB_SERIAL, LEGACY_CONFIG);
        verify(adbClient, never()).readTextFile(ADB_SERIAL, LEGACY_CONFIG);
    }
}
