package com.finops.worker.parser;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link EncodingDetector} — the juniversalchardet wrapper
 * that auto-detects character encoding from input streams.
 */
@DisplayName("EncodingDetector — Automatic Encoding Detection")
class EncodingDetectorTest {

    private EncodingDetector detector;

    @BeforeEach
    void setUp() {
        detector = new EncodingDetector();
    }

    @Test
    @DisplayName("UTF-8 content with BOM is detected as UTF-8")
    void testUTF8WithBOMDetection() {
        // UTF-8 BOM: EF BB BF
        byte[] bom = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        byte[] content = "Hello, World! Banking data 2025".getBytes(StandardCharsets.UTF_8);
        byte[] withBom = new byte[bom.length + content.length];
        System.arraycopy(bom, 0, withBom, 0, bom.length);
        System.arraycopy(content, 0, withBom, bom.length, content.length);

        BufferedInputStream bis = new BufferedInputStream(new ByteArrayInputStream(withBom));
        Charset result = detector.detect(bis);

        assertThat(result.name()).containsIgnoringCase("UTF-8");
    }

    @Test
    @DisplayName("Pure ASCII content falls back to UTF-8 (default)")
    void testASCIIFallsBackToUTF8() {
        byte[] asciiContent = "01,ORIGBANK,DESTBANK,250320,1200,1,80/".getBytes(StandardCharsets.US_ASCII);

        BufferedInputStream bis = new BufferedInputStream(new ByteArrayInputStream(asciiContent));
        Charset result = detector.detect(bis);

        // ASCII is a subset of UTF-8 — detector correctly falls back
        assertThat(result).isEqualTo(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("Empty stream returns UTF-8 fallback")
    void testEmptyStreamReturnsUTF8() {
        BufferedInputStream bis = new BufferedInputStream(new ByteArrayInputStream(new byte[0]));
        Charset result = detector.detect(bis);

        assertThat(result).isEqualTo(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("Byte array overload detects correctly")
    void testByteArrayOverload() {
        byte[] data = "Simple test data for encoding detection".getBytes(StandardCharsets.UTF_8);
        Charset result = detector.detect(data);

        assertThat(result).isNotNull();
        // Pure ASCII/UTF-8 content → UTF-8 expected
        assertThat(result).isEqualTo(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("Null byte array returns UTF-8 fallback")
    void testNullByteArrayReturnsUTF8() {
        Charset result = detector.detect((byte[]) null);
        assertThat(result).isEqualTo(StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("Empty byte array returns UTF-8 fallback")
    void testEmptyByteArrayReturnsUTF8() {
        Charset result = detector.detect(new byte[0]);
        assertThat(result).isEqualTo(StandardCharsets.UTF_8);
    }
}
