package com.finops.worker.parser;

import lombok.extern.slf4j.Slf4j;
import org.mozilla.universalchardet.UniversalDetector;
import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/**
 * Automatic character encoding detection using Mozilla's universalchardet algorithm.
 *
 * <p>Sniffs the first 4KB of the input stream to detect encoding. Supports:
 * <ul>
 *   <li>UTF-8 (with and without BOM)</li>
 *   <li>UTF-16 BE/LE</li>
 *   <li>Shift-JIS (Japanese — Zengin format)</li>
 *   <li>EUC-JP, ISO-2022-JP</li>
 *   <li>GBK, GB2312, GB18030 (Chinese)</li>
 *   <li>EUC-KR (Korean)</li>
 *   <li>Windows-1252 (Western European — many legacy bank exports)</li>
 *   <li>ISO-8859-1 through ISO-8859-15</li>
 *   <li>KOI8-R, KOI8-U (Russian)</li>
 *   <li>TIS-620, Windows-874 (Thai)</li>
 * </ul>
 *
 * <p><strong>Fallback:</strong> If encoding cannot be detected (e.g., pure ASCII),
 * falls back to UTF-8 as the safest default.
 *
 * <p><strong>Dependency:</strong> {@code com.github.albfernandez:juniversalchardet:2.5.0}
 * (200KB, zero transitive dependencies).
 */
@Slf4j
@Component
public class EncodingDetector {

    private static final int SNIFF_SIZE = 4096;

    /**
     * Detect the character encoding of the input stream.
     * The stream must support mark/reset (use {@link BufferedInputStream}).
     *
     * @param stream buffered input stream with mark support
     * @return detected charset, or UTF-8 as default
     */
    public Charset detect(BufferedInputStream stream) {
        try {
            stream.mark(SNIFF_SIZE + 1024);
            byte[] buf = new byte[SNIFF_SIZE];
            int bytesRead = stream.read(buf);
            stream.reset();

            if (bytesRead <= 0) {
                return StandardCharsets.UTF_8;
            }

            UniversalDetector detector = new UniversalDetector(null);
            detector.handleData(buf, 0, bytesRead);
            detector.dataEnd();

            String detectedName = detector.getDetectedCharset();
            detector.reset();

            if ("US-ASCII".equalsIgnoreCase(detectedName)) {
                return StandardCharsets.UTF_8;
            }

            if (detectedName != null) {
                try {
                    Charset charset = Charset.forName(detectedName);
                    log.info("Encoding detected: {} (confidence: detected)", detectedName);
                    return charset;
                } catch (Exception e) {
                    log.warn("Detected encoding '{}' is not supported by JVM, falling back to UTF-8",
                            detectedName);
                }
            }

            log.debug("Encoding not detected, using UTF-8 default");
            return StandardCharsets.UTF_8;

        } catch (Exception e) {
            log.warn("Encoding detection failed, using UTF-8: {}", e.getMessage());
            return StandardCharsets.UTF_8;
        }
    }

    /**
     * Detect encoding from a raw byte array (for headerless detection).
     */
    public Charset detect(byte[] data) {
        if (data == null || data.length == 0) {
            return StandardCharsets.UTF_8;
        }

        UniversalDetector detector = new UniversalDetector(null);
        detector.handleData(data, 0, data.length);
        detector.dataEnd();

        String detectedName = detector.getDetectedCharset();
        detector.reset();

        if ("US-ASCII".equalsIgnoreCase(detectedName)) {
            return StandardCharsets.UTF_8;
        }

        if (detectedName != null) {
            try {
                return Charset.forName(detectedName);
            } catch (Exception e) {
                log.warn("Detected encoding '{}' not supported, using UTF-8", detectedName);
            }
        }

        return StandardCharsets.UTF_8;
    }
}
