package com.app.common.services;

import com.app.common.services.WindowsCommandService.CommandResult;
import com.sun.jna.platform.win32.COM.COMUtils;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.Kernel32Util;
import com.sun.jna.platform.win32.Ole32;
import com.sun.jna.platform.win32.Shell32;
import com.sun.jna.platform.win32.ShellAPI;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinError;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.platform.win32.WinUser;
import com.sun.jna.ptr.IntByReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

final class ElevatedPowerShellRunner {

    private static final Logger log = LoggerFactory.getLogger(WindowsCommandService.class);
    private static final int COMMAND_TIMEOUT_SECONDS = 360;
    private static final int LAUNCH_FAILED_EXIT_CODE = 17;
    private static final int WAIT_POLL_MILLIS = 250;
    private static final int TERMINATION_WAIT_MILLIS = 5_000;
    private static final int SEE_MASK_NOASYNC = 0x00000100;

    private ElevatedPowerShellRunner() {
    }

    static CommandResult run(String powershellPath, String script) throws InterruptedException {
        ElevatedProcess process = launch(powershellPath, script);
        if (process.failure() != null) {
            return process.failure();
        }

        try {
            return waitFor(process.handle(), process.id());
        } finally {
            closeHandle(process.handle(), process.id());
        }
    }

    private static ElevatedProcess launch(String powershellPath, String script) {
        WinNT.HRESULT comResult = Ole32.INSTANCE.CoInitializeEx(
                null,
                Ole32.COINIT_APARTMENTTHREADED | Ole32.COINIT_DISABLE_OLE1DDE);
        boolean comInitialized = COMUtils.SUCCEEDED(comResult);
        if (!comInitialized && comResult.intValue() != WinError.RPC_E_CHANGED_MODE) {
            return ElevatedProcess.failed(new CommandResult(
                    LAUNCH_FAILED_EXIT_CODE,
                    "CoInitializeEx failed (HRESULT=0x%08X)".formatted(comResult.intValue())));
        }
        try {
            return shellExecute(powershellPath, script);
        } finally {
            if (comInitialized) {
                Ole32.INSTANCE.CoUninitialize();
            }
        }
    }

    private static ElevatedProcess shellExecute(String powershellPath, String script) {
        ShellAPI.SHELLEXECUTEINFO executeInfo = new ShellAPI.SHELLEXECUTEINFO();
        executeInfo.fMask = Shell32.SEE_MASK_NOCLOSEPROCESS
                | Shell32.SEE_MASK_FLAG_NO_UI
                | SEE_MASK_NOASYNC;
        executeInfo.lpVerb = "runas";
        executeInfo.lpFile = powershellPath;
        executeInfo.lpParameters = buildParameters(script);
        executeInfo.nShow = WinUser.SW_HIDE;

        log.info("[elevated-powershell] Requesting elevation. executable={}, scriptChars={}",
                powershellPath, script.length());
        if (!Shell32.INSTANCE.ShellExecuteEx(executeInfo)) {
            int errorCode = Kernel32.INSTANCE.GetLastError();
            if (errorCode == WinError.ERROR_CANCELLED) {
                return ElevatedProcess.failed(new CommandResult(
                        WindowsCommandService.ELEVATION_CANCELLED_EXIT_CODE,
                        "UAC was cancelled"));
            }
            return ElevatedProcess.failed(new CommandResult(
                    LAUNCH_FAILED_EXIT_CODE,
                    windowsError("ShellExecuteEx failed", errorCode)));
        }

        WinNT.HANDLE handle = executeInfo.hProcess;
        if (handle == null || handle.getPointer() == null) {
            return ElevatedProcess.failed(new CommandResult(
                    LAUNCH_FAILED_EXIT_CODE,
                    "ShellExecuteEx returned no process handle"));
        }

        int processId = Kernel32.INSTANCE.GetProcessId(handle);
        log.info("[elevated-powershell] Elevated process started. pid={}", processId);
        return ElevatedProcess.started(handle, processId);
    }

    private static String buildParameters(String script) {
        return "-NoProfile -NonInteractive -WindowStyle Hidden -Command "
                + quoteArgument(script);
    }

    private static String quoteArgument(String value) {
        StringBuilder quoted = new StringBuilder(value.length() + 2).append('"');
        int pendingBackslashes = 0;
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (character == '\\') {
                pendingBackslashes++;
            } else if (character == '"') {
                quoted.append("\\".repeat(pendingBackslashes * 2 + 1)).append('"');
                pendingBackslashes = 0;
            } else {
                quoted.append("\\".repeat(pendingBackslashes)).append(character);
                pendingBackslashes = 0;
            }
        }
        return quoted.append("\\".repeat(pendingBackslashes * 2)).append('"').toString();
    }

    private static CommandResult waitFor(WinNT.HANDLE handle, int processId) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(COMMAND_TIMEOUT_SECONDS);
        while (true) {
            if (Thread.interrupted()) {
                terminate(handle, processId, "interrupted");
                throw new InterruptedException("Elevated PowerShell interrupted");
            }

            long remainingNanos = deadline - System.nanoTime();
            if (remainingNanos <= 0) {
                terminate(handle, processId, "timed out");
                return new CommandResult(
                        WindowsCommandService.PROCESS_TIMEOUT_EXIT_CODE,
                        "Elevated PowerShell timed out after " + COMMAND_TIMEOUT_SECONDS + " seconds");
            }

            int waitMillis = (int) Math.min(
                    WAIT_POLL_MILLIS,
                    Math.max(1, TimeUnit.NANOSECONDS.toMillis(remainingNanos)));
            int waitResult = Kernel32.INSTANCE.WaitForSingleObject(handle, waitMillis);
            if (waitResult == WinError.WAIT_TIMEOUT) {
                continue;
            }
            if (waitResult != WinBase.WAIT_OBJECT_0) {
                terminate(handle, processId, "wait failed");
                return new CommandResult(
                        LAUNCH_FAILED_EXIT_CODE,
                        windowsError("WaitForSingleObject failed", Kernel32.INSTANCE.GetLastError()));
            }

            return exitResult(handle, processId);
        }
    }

    private static CommandResult exitResult(WinNT.HANDLE handle, int processId) {
        IntByReference exitCode = new IntByReference();
        if (!Kernel32.INSTANCE.GetExitCodeProcess(handle, exitCode)) {
            return new CommandResult(
                    LAUNCH_FAILED_EXIT_CODE,
                    windowsError("GetExitCodeProcess failed", Kernel32.INSTANCE.GetLastError()));
        }
        log.info("[elevated-powershell] Elevated process exited. pid={}, exitCode={}",
                processId, exitCode.getValue());
        return new CommandResult(exitCode.getValue(), "");
    }

    private static void terminate(WinNT.HANDLE handle, int processId, String reason) {
        if (Kernel32.INSTANCE.WaitForSingleObject(handle, 0) == WinBase.WAIT_OBJECT_0) {
            return;
        }

        boolean treeKillRequested = requestProcessTreeTermination(processId);
        if (!treeKillRequested
                && !Kernel32.INSTANCE.TerminateProcess(handle, WindowsCommandService.PROCESS_TIMEOUT_EXIT_CODE)) {
            log.warn("[elevated-powershell] Could not terminate elevated process. pid={}, reason={}, error={}",
                    processId, reason, Kernel32.INSTANCE.GetLastError());
            return;
        }

        int waitResult = Kernel32.INSTANCE.WaitForSingleObject(handle, TERMINATION_WAIT_MILLIS);
        if (waitResult == WinBase.WAIT_OBJECT_0) {
            log.warn("[elevated-powershell] Elevated process terminated. pid={}, reason={}", processId, reason);
        } else {
            log.warn("[elevated-powershell] Elevated process did not terminate promptly. pid={}, reason={}, wait={}",
                    processId, reason, waitResult);
        }
    }

    private static boolean requestProcessTreeTermination(int processId) {
        try {
            Process killer = new ProcessBuilder(
                    "taskkill", "/PID", Integer.toString(processId), "/T", "/F")
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();
            if (!killer.waitFor(5, TimeUnit.SECONDS)) {
                killer.destroyForcibly();
                return false;
            }
            return killer.exitValue() == 0;
        } catch (IOException e) {
            log.debug("[elevated-powershell] Could not start taskkill for PID {}", processId, e);
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void closeHandle(WinNT.HANDLE handle, int processId) {
        if (!Kernel32.INSTANCE.CloseHandle(handle)) {
            log.debug("[elevated-powershell] Could not close process handle. pid={}, error={}",
                    processId, Kernel32.INSTANCE.GetLastError());
        }
    }

    private static String windowsError(String operation, int errorCode) {
        try {
            return operation + " (Win32 error=" + errorCode + ": "
                    + Kernel32Util.formatMessageFromLastErrorCode(errorCode).trim() + ")";
        } catch (RuntimeException e) {
            return operation + " (Win32 error=" + errorCode + ")";
        }
    }

    private record ElevatedProcess(WinNT.HANDLE handle, int id, CommandResult failure) {

        private static ElevatedProcess started(WinNT.HANDLE handle, int id) {
            return new ElevatedProcess(handle, id, null);
        }

        private static ElevatedProcess failed(CommandResult failure) {
            return new ElevatedProcess(null, 0, failure);
        }
    }
}
