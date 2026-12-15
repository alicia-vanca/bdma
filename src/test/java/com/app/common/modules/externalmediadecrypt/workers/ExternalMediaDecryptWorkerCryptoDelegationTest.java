package com.app.common.modules.externalmediadecrypt.workers;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ApplicationEventPublisher;

import com.app.common.modules.crypto.services.BodycamCryptoService;

final class ExternalMediaDecryptWorkerCryptoDelegationTest {

    @TempDir
    Path root;

    @Test
    @SuppressWarnings("unchecked")
    void delegatesEncryptedInputAndCancellationToCryptoFacade() throws Exception {
        BodycamCryptoService cryptoService = mock(BodycamCryptoService.class);
        BiConsumer<Long, Long> progressCallback = mock(BiConsumer.class);
        BooleanSupplier isCancelled = mock(BooleanSupplier.class);
        Path encrypted = root.resolve("selected_enc.mp4");
        Path output = root.resolve("selected.tmp");
        ExternalMediaDecryptWorker worker = new ExternalMediaDecryptWorker(
                cryptoService,
                mock(ApplicationEventPublisher.class),
                List.of(encrypted),
                root,
                new ExternalMediaDecryptWorker.ProgressStateUpdater(
                        ignored -> {
                        }, ignored -> {
                        }, ignored -> {
                        }),
                new ExternalMediaDecryptWorker.WorkerLifecycleHooks(
                        () -> false, ignored -> {
                        }));

        Method decryptFile = ExternalMediaDecryptWorker.class.getDeclaredMethod(
                "decryptFile", Path.class, Path.class,
                BiConsumer.class, BooleanSupplier.class);
        decryptFile.setAccessible(true);
        decryptFile.invoke(worker, encrypted, output, progressCallback, isCancelled);

        verify(cryptoService).decryptMediaFile(
                encrypted, output, progressCallback, isCancelled);
    }
}