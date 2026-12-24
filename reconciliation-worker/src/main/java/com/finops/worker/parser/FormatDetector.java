package com.finops.worker.parser;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Finds the format of a file from its first bytes. The content counts more than the name, because
 * banks use extensions freely; the name decides only when the content gives no hint.
 */
public final class FormatDetector {

    /** Number of bytes needed. */
    public static final int HEADER_SIZE = 1024;

    /** Has no parser, because it is read by interpretation. */
    public static final String PDF = "PDF";

    private static final Map<String, List<String>> EXTENSIONS = Map.of(
            "XLSX", List.of("xlsx"),
            "MT940", List.of("sta", "mt940", "940"),
            "CAMT053", List.of("xml", "camt053", "camt052", "camt054"),
            "BAI2", List.of("bai", "bai2"),
            "CNAB", List.of("ret", "rem"),
            "NACHA", List.of("ach", "nacha"),
            "ABA", List.of("aba", "cemtext"),
            "CFONB120", List.of("cfonb", "afb"),
            "CSV", List.of("csv", "txt"));

    private FormatDetector() {
    }

    public static String detect(byte[] header, String fileName) {
        if (header.length == 0) {
            throw new StatementFormatException("The file is empty");
        }
        String text = new String(header, StandardCharsets.ISO_8859_1);
        if (text.startsWith("%PDF")) {
            return PDF;
        }
        if (text.startsWith("PK")) {
            return "XLSX"; // a zip archive
        }
        if (text.startsWith("ï»¿")) {
            text = text.substring(3); // UTF-8 byte order mark
        }
        if (text.stripLeading().startsWith("<")) {
            return "CAMT053";
        }
        if (text.startsWith("{1:") || text.stripLeading().startsWith(":20:") || text.contains("\n:20:")) {
            return "MT940";
        }
        String padded = text.lines().findFirst().orElse("");
        String line = padded.stripTrailing();
        // Headers that cannot be anything else, even with a comma in a name
        if (line.matches("^\\d{3}00000 {9}[\\d ].{100,}$")) {
            return "CNAB";
        }
        if (line.startsWith("101") && line.startsWith("094101", 34)) {
            return "NACHA";
        }
        if (line.startsWith("01REMESSA") || line.startsWith("02RETORNO")) {
            throw new StatementFormatException("CNAB 400 files are not supported, only CNAB 240");
        }
        if (line.startsWith("01,")) {
            return "BAI2";
        }
        boolean table = line.contains(",") || line.contains(";") || line.contains("\t");
        if (!table) {
            // Fixed-width formats, by record type and length of the first line. Some systems cut off
            // the spaces at the end, so shorter lines are accepted as well.
            if (padded.length() > 120 && padded.length() <= 240 && padded.charAt(7) == '0') {
                return "CNAB";
            }
            if (line.matches("^101[ \\d].{20,90}$")) {
                return "NACHA";
            }
            // Without line breaks, the next record follows right behind
            if (line.matches("^01\\d{5}.{70,113}(0[1457].*)?$")) {
                return "CFONB120";
            }
            if (line.matches("^0(\\d{3}-\\d{3}| {7})[\\w -]{9} (\\d{2}[A-Z]{3} {7}.{26}.*|.{20,102})$")) {
                return "ABA";
            }
        }
        return fromExtension(fileName);
    }

    private static String fromExtension(String fileName) {
        String extension = fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        return EXTENSIONS.entrySet().stream()
                .filter(entry -> entry.getValue().contains(extension))
                .map(Map.Entry::getKey)
                .findFirst()
                .orElseThrow(() -> new StatementFormatException("Unknown file format"));
    }
}
