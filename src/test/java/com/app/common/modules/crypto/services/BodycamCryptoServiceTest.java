package com.app.common.modules.crypto.services;

import com.app.common.modules.crypto.exceptions.CryptoException;
import com.app.common.modules.crypto.helpers.KeyMaterialHelper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

final class BodycamCryptoServiceTest {
    private static final String LEGACY_AES_CTR_PASSWORD = "legacy-test-password";
    private static final int FIRST_TAG_OFFSET = 96 + 96;

    @TempDir
    Path root;

    @Test
    void decryptsSegmentedAesGcmWithDcamPasswordWhenMagicMatches() throws Exception {
        Path encrypted = root.resolve("segmented_enc.mp4");
        Path output = root.resolve("segmented-output.mp4");
        Files.write(encrypted, DcamSegmentedGcmContractVector.encrypted());
        AesCtrCryptoService aesCtrCryptoService = mock(AesCtrCryptoService.class);

        service(aesCtrCryptoService).decryptMediaFile(encrypted, output);

        assertArrayEquals(DcamSegmentedGcmContractVector.plaintext(), Files.readAllBytes(output));
        verifyNoInteractions(aesCtrCryptoService);
    }

    @Test
    void detectedSegmentedAesGcmFailureNeverFallsBackToAesCtr() throws Exception {
        byte[] encryptedBytes = DcamSegmentedGcmContractVector.encrypted();
        encryptedBytes[FIRST_TAG_OFFSET] ^= 1;
        Path encrypted = root.resolve("tampered-segmented_enc.mp4");
        Path output = root.resolve("tampered-segmented-output.mp4");
        Files.write(encrypted, encryptedBytes);
        AesCtrCryptoService aesCtrCryptoService = mock(AesCtrCryptoService.class);

        assertThrows(CryptoException.class,
                () -> service(aesCtrCryptoService).decryptMediaFile(encrypted, output));

        verifyNoInteractions(aesCtrCryptoService);
        assertFalse(Files.exists(output));
    }

    @Test
    void decryptsLegacyAesCtrWithLegacyPasswordWhenSegmentedMagicIsAbsent() throws Exception {
        byte[] plaintext = "legacy-bodycam-media".getBytes(StandardCharsets.UTF_8);
        Path encrypted = root.resolve("legacy_enc.mp4");
        Path output = root.resolve("legacy-output.mp4");
        Files.write(encrypted, legacyEncrypt(plaintext));

        service(new AesCtrCryptoService()).decryptMediaFile(encrypted, output);

        assertArrayEquals(plaintext, Files.readAllBytes(output));
    }

    private BodycamCryptoService service(AesCtrCryptoService aesCtrCryptoService) {
        return new BodycamCryptoService(
                aesCtrCryptoService,
                new SegmentedAesGcmCryptoService(new AesGcmCryptoService()),
                LEGACY_AES_CTR_PASSWORD,
                DcamSegmentedGcmContractVector.TEST_PASSWORD);
    }

    private static byte[] legacyEncrypt(byte[] plaintext) throws Exception {
        byte[] key = MessageDigest.getInstance("SHA-256")
                .digest(LEGACY_AES_CTR_PASSWORD.getBytes(StandardCharsets.UTF_8));
        byte[] iv = new byte[16];
        try {
            Cipher cipher = Cipher.getInstance("AES/CTR/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new IvParameterSpec(iv));
            return cipher.doFinal(plaintext);
        } finally {
            KeyMaterialHelper.clear(key);
            KeyMaterialHelper.clear(iv);
        }
    }

}
