package com.app.common.modules.foldermanager.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.app.common.modules.foldermanager.dtos.StorageVolume;
import com.app.common.services.WindowsCommandService;

class DefaultStorageLocationServiceTest {

    private final WindowsCommandService windowsCommandService = mock(WindowsCommandService.class);
    private final DefaultStorageLocationService service = new DefaultStorageLocationService(windowsCommandService);

    @Test
    void selectsVolumeWithMostFreeSpaceOnAnotherPhysicalDisk() {
        List<StorageVolume> volumes = List.of(
                volume(0, "C", 500, "NVMe"),
                volume(1, "D", 1_000, "SATA"),
                volume(2, "E", 2_000, "NVMe"));

        assertThat(service.selectBackupRoot(volumes, "C")).contains("E");
    }

    @Test
    void prefersAnotherPhysicalDiskOverLargerPartitionOnOperatingSystemDisk() {
        List<StorageVolume> volumes = List.of(
                volume(0, "C", 500, "NVMe"),
                volume(0, "D", 5_000, "NVMe"),
                volume(1, "E", 1_000, "SATA"));

        assertThat(service.selectBackupRoot(volumes, "C")).contains("E");
    }

    @Test
    void excludesRemovableNetworkVirtualAndOfflineVolumes() {
        List<StorageVolume> volumes = List.of(
                volume(0, "C", 500, "NVMe"),
                volume(1, "D", 9_000, "USB"),
                new StorageVolume(2, "E", 8_000, "SATA", "Network", false, false, "Online"),
                volume(3, "F", 7_000, "File Backed Virtual"),
                new StorageVolume(4, "G", 6_000, "SATA", "Fixed", true, false, "Offline"),
                new StorageVolume(5, "H", 5_000, "SATA", "Fixed", false, true, "Online"),
                volume(6, "I", 1_000, "SAS"));

        assertThat(service.selectBackupRoot(volumes, "C")).contains("I");
    }

    @Test
    void usesDriveLetterAsDeterministicTieBreaker() {
        List<StorageVolume> volumes = List.of(
                volume(0, "C", 500, "NVMe"),
                volume(1, "E", 1_000, "SATA"),
                volume(2, "D", 1_000, "SATA"));

        assertThat(service.selectBackupRoot(volumes, "C")).contains("D");
    }

    @Test
    void selectsLargestOtherPartitionWhenNoSeparatePhysicalDiskIsAvailable() {
        List<StorageVolume> volumes = List.of(
                volume(0, "C", 500, "NVMe"),
                volume(0, "D", 1_000, "NVMe"),
                volume(0, "E", 2_000, "NVMe"));

        assertThat(service.selectBackupRoot(volumes, "C")).contains("E");
    }

    @Test
    void returnsEmptyWhenOperatingSystemPartitionIsTheOnlyEligibleVolume() {
        assertThat(service.selectBackupRoot(List.of(volume(0, "C", 500, "NVMe")), "C")).isEmpty();
    }

    @Test
    void returnsEmptyWhenInventoryCannotIdentifyOperatingSystemDisk() {
        assertThat(service.selectBackupRoot(List.of(volume(1, "D", 1_000, "SATA")), "C")).isEmpty();
    }

    @Test
    void parsesWindowsInventoryAndReturnsSelectedRoot() throws Exception {
        when(windowsCommandService.runPowerShell(anyString())).thenReturn("""
                [{"DiskNumber":0,"DriveLetter":"C","FreeBytes":500,"BusType":"NVMe","DriveType":"Fixed","IsOffline":false,"IsReadOnly":false,"OperationalStatus":"Online"},
                 {"DiskNumber":1,"DriveLetter":"D","FreeBytes":1000,"BusType":"SATA","DriveType":"Fixed","IsOffline":false,"IsReadOnly":false,"OperationalStatus":"Online"}]
                """);

        assertThat(service.findBackupRoot(Path.of("C:\\"))).contains(Path.of("D:\\"));
    }

    @Test
    void returnsEmptyWhenWindowsInventoryFails() throws Exception {
        when(windowsCommandService.runPowerShell(anyString())).thenThrow(new IOException("inventory unavailable"));

        assertThat(service.findBackupRoot(Path.of("C:\\"))).isEmpty();
    }

    @Test
    void emptyInventoryRetainsLastKnownVolumeMetadata() throws Exception {
        when(windowsCommandService.runPowerShell(anyString()))
                .thenReturn(removableVolumeInventory("D"))
                .thenReturn("[]");

        service.discoverVolumes();
        assertThat(service.isOnRemovableVolume(nonexistentPathOn("D"))).isTrue();

        service.discoverVolumes();
        assertThat(service.isOnRemovableVolume(nonexistentPathOn("D"))).isTrue();
    }

    @Test
    void failedInventoryRetainsLastKnownVolumeMetadata() throws Exception {
        when(windowsCommandService.runPowerShell(anyString()))
                .thenReturn(removableVolumeInventory("D"))
                .thenThrow(new IOException("inventory unavailable"));

        service.discoverVolumes();
        assertThat(service.isOnRemovableVolume(nonexistentPathOn("D"))).isTrue();

        service.discoverVolumes();
        assertThat(service.isOnRemovableVolume(nonexistentPathOn("D"))).isTrue();
    }

    private String removableVolumeInventory(String driveLetter) {
        return """
                [{"DiskNumber":1,"DriveLetter":"%s","FreeBytes":1000,"BusType":"USB","DriveType":"Fixed","IsOffline":false,"IsReadOnly":false,"OperationalStatus":"Online"}]
                """.formatted(driveLetter);
    }

    private Path nonexistentPathOn(String driveLetter) {
        return Path.of(driveLetter + ":\\", "bdma-volume-cache-test-path-that-does-not-exist");
    }

    private StorageVolume volume(int diskNumber, String driveLetter, long freeBytes, String busType) {
        return new StorageVolume(diskNumber, driveLetter, freeBytes, busType, "Fixed", false, false, "Online");
    }
}
