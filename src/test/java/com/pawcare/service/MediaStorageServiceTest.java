package com.pawcare.service;

import com.pawcare.exception.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class MediaStorageServiceTest {

    @TempDir
    Path tempDir;
    private MediaStorageService service;

    // Valid JPEG header (FF D8 FF E0 + some bytes)
    private static final byte[] VALID_JPEG = new byte[]{
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0,
            0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00
    };

    // Valid PNG header (89 50 4E 47 0D 0A 1A 0A + IHDR chunk)
    private static final byte[] VALID_PNG = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52
    };

    @BeforeEach
    void setUp() {
        service = new MediaStorageService(tempDir);
    }

    @Test
    void shouldStoreValidJpegFile() throws IOException {
        InputStream input = new ByteArrayInputStream(VALID_JPEG);
        String fileName = service.store(input, "image/jpeg", "photo.jpg", VALID_JPEG.length);

        assertNotNull(fileName);
        assertTrue(fileName.endsWith(".jpg"));
        assertTrue(Files.exists(tempDir.resolve(fileName)));
        byte[] stored = Files.readAllBytes(tempDir.resolve(fileName));
        assertArrayEquals(VALID_JPEG, stored);
    }

    @Test
    void shouldStoreValidPngFile() throws IOException {
        InputStream input = new ByteArrayInputStream(VALID_PNG);
        String fileName = service.store(input, "image/png", "photo.png", VALID_PNG.length);

        assertNotNull(fileName);
        assertTrue(fileName.endsWith(".png"));
        assertTrue(Files.exists(tempDir.resolve(fileName)));
    }

    @Test
    void shouldRejectFileWithFakeMimeButInvalidMagicBytes() {
        // GIF magic bytes but client claims image/jpeg
        byte[] gifBytes = {0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00};
        InputStream input = new ByteArrayInputStream(gifBytes);

        ApiException ex = assertThrows(ApiException.class, () ->
                service.store(input, "image/jpeg", "fake.jpg", gifBytes.length));
        assertEquals(400, ex.getStatus());
        assertTrue(ex.getMessage().contains("JPEG") || ex.getMessage().contains("PNG"));
    }

    @Test
    void shouldRejectTextFileDisguisedAsJpeg() {
        byte[] textBytes = "This is not an image at all".getBytes();
        InputStream input = new ByteArrayInputStream(textBytes);

        ApiException ex = assertThrows(ApiException.class, () ->
                service.store(input, "image/jpeg", "malicious.jpg", textBytes.length));
        assertEquals(400, ex.getStatus());
    }

    @Test
    void shouldRejectFileLargerThan5MB() {
        // Test with declared size > 5 MB
        InputStream input = new ByteArrayInputStream(VALID_JPEG);

        ApiException ex = assertThrows(ApiException.class, () ->
                service.store(input, "image/jpeg", "big.jpg", 6 * 1024 * 1024));
        assertEquals(400, ex.getStatus());
        assertTrue(ex.getMessage().contains("5 Mo"));
    }

    @Test
    void shouldRejectEmptyFile() {
        InputStream input = new ByteArrayInputStream(new byte[0]);

        ApiException ex = assertThrows(ApiException.class, () ->
                service.store(input, "image/jpeg", "empty.jpg", 0));
        assertEquals(400, ex.getStatus());
    }

    @Test
    void shouldResolveValidFileName() {
        Path resolved = service.resolve("abc123.jpg");
        assertTrue(resolved.startsWith(tempDir));
        assertEquals("abc123.jpg", resolved.getFileName().toString());
    }

    @Test
    void shouldBlockPathTraversalInResolve() {
        // Even if someone passes a traversal path, only the filename is used
        Path resolved = service.resolve("../../../etc/passwd");
        assertTrue(resolved.startsWith(tempDir));
        assertEquals("passwd", resolved.getFileName().toString());
    }

    @Test
    void shouldRejectNullOrBlankFileNameInResolve() {
        assertThrows(ApiException.class, () -> service.resolve(null));
        assertThrows(ApiException.class, () -> service.resolve(""));
        assertThrows(ApiException.class, () -> service.resolve("   "));
    }

    @Test
    void shouldDetectMimeTypesCorrectly() {
        assertEquals("image/jpeg", MediaStorageService.detectMimeType(VALID_JPEG));
        assertEquals("image/png", MediaStorageService.detectMimeType(VALID_PNG));
        assertNull(MediaStorageService.detectMimeType(new byte[]{0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00}));
        assertNull(MediaStorageService.detectMimeType(new byte[]{0x00, 0x00}));
    }
}
