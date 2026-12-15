package com.app.common.modules.crypto.services;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.app.common.modules.crypto.constants.CryptoConstants;
import com.app.common.modules.crypto.exceptions.CryptoException;
import com.app.common.modules.crypto.helpers.KeyDerivationHelper;
import com.app.common.modules.crypto.helpers.KeyMaterialHelper;

/**
 * Detects encrypted media format and delegates decryption to the matching
 * algorithm service. Files without Segmented AES-GCM magic retain the legacy
 * AES-256-CTR compatibility flow.
 */
@Service
public class BodycamCryptoService {

    private final AesCtrCryptoService aesCtrCryptoService;
    private final SegmentedAesGcmCryptoService segmentedAesGcmCryptoService;
    private final String legacyAesCtrPassword;
    private final String dcamSegmentedAesGcmPassword;

    public BodycamCryptoService(AesCtrCryptoService aesCtrCryptoService,
            SegmentedAesGcmCryptoService segmentedAesGcmCryptoService,
            @Value("${bodycam.crypto.password:${BODYCAM_CRYPTO_PASSWORD:}}") String legacyAesCtrPassword,
            @Value("${dcam.crypto.password:${DCAM_CRYPTO_PASSWORD:}}") String dcamSegmentedAesGcmPassword) {
        this.aesCtrCryptoService = aesCtrCryptoService;
        this.segmentedAesGcmCryptoService = segmentedAesGcmCryptoService;
        this.legacyAesCtrPassword = legacyAesCtrPassword;
        this.dcamSegmentedAesGcmPassword = dcamSegmentedAesGcmPassword;
    }

    public void decryptMediaFile(Path encryptedFile, Path outputFile,
            BiConsumer<Long, Long> progressCallback, BooleanSupplier isCancelled) {
        if (segmentedAesGcmCryptoService.isSegmentedAesGcm(encryptedFile)) {
            long totalBytes = fileSize(encryptedFile);
            if (progressCallback != null) {
                progressCallback.accept(0L, totalBytes);
            }
            segmentedAesGcmCryptoService.decrypt(encryptedFile, outputFile,
                    configuredPassword(dcamSegmentedAesGcmPassword, "DCAM segmented AES-GCM"),
                    isCancelled);
            if (progressCallback != null) {
                progressCallback.accept(totalBytes, totalBytes);
            }
            return;
        }

        byte[] key = KeyDerivationHelper.sha256Password(
                configuredPassword(legacyAesCtrPassword, "legacy AES-CTR"));
        byte[] iv = CryptoConstants.fixedZeroIv();
        try {
            if (progressCallback == null && isCancelled == null) {
                aesCtrCryptoService.decrypt(encryptedFile, outputFile, key, iv);
            } else {
                aesCtrCryptoService.decrypt(encryptedFile, outputFile, key, iv,
                        progressCallback, isCancelled);
            }
        } finally {
            KeyMaterialHelper.clear(key);
            KeyMaterialHelper.clear(iv);
        }
    }

    public void decryptMediaFile(Path encryptedFile, Path outputFile) {
        decryptMediaFile(encryptedFile, outputFile, null, null);
    }

    private long fileSize(Path encryptedFile) {
        try {
            return Files.size(encryptedFile);
        } catch (IOException error) {
            throw new CryptoException("Cannot read encrypted media size: " + encryptedFile, error);
        }
    }

    private String configuredPassword(String password, String algorithm) {
        if (password == null || password.isBlank()) {
            throw new CryptoException(algorithm + " password is not configured.");
        }
        return password;
    }

}