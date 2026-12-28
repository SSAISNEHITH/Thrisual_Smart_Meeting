package com.example.meetingminutes.util;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.regex.Pattern;

public final class SecuritySanitizer {

    private static final Pattern CONTROL_SINGLE_LINE = Pattern.compile("[\\x00-\\x1F\\x7F]");
    private static final Pattern CONTROL_MULTI_LINE = Pattern.compile("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]");
    private static final Pattern BAD_FILENAME_CHARS = Pattern.compile("[\\x00-\\x1F\\x7F<>:\"/\\\\|?*]+");
    private static final Pattern BCP47 = Pattern.compile("^[a-zA-Z]{2,3}(?:-[a-zA-Z0-9]{2,8})*$");

    private SecuritySanitizer() {}

    public static String sanitizeSingleLine(String input) {
        if (input == null) return "";
        return CONTROL_SINGLE_LINE.matcher(input).replaceAll(" ").replaceAll("\\s+", " ").trim();
    }

    public static String sanitizeMultiLine(String input) {
        if (input == null) return "";
        return CONTROL_MULTI_LINE.matcher(input).replaceAll("").trim();
    }

    public static String sanitizeNullable(String input, boolean singleLine) {
        if (input == null) return null;
        String cleaned = singleLine ? sanitizeSingleLine(input) : sanitizeMultiLine(input);
        if (cleaned.isEmpty()
                || cleaned.equalsIgnoreCase("not specified")
                || cleaned.equalsIgnoreCase("none")
                || cleaned.equalsIgnoreCase("n/a")
                || cleaned.equalsIgnoreCase("unknown")) {
            return null;
        }
        return cleaned;
    }

    public static String sanitizeFilename(String rawName, String fallback) {
        if (rawName == null || rawName.isBlank()) return fallback;
        String normalized = rawName.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        String base = slash >= 0 ? normalized.substring(slash + 1) : normalized;
        String cleaned = BAD_FILENAME_CHARS.matcher(base).replaceAll("_").trim();
        while (cleaned.startsWith(".")) {
            cleaned = cleaned.substring(1);
        }
        if (cleaned.length() > 120) {
            cleaned = cleaned.substring(0, 120);
        }
        return cleaned.isBlank() ? fallback : cleaned;
    }

    public static String buildContentDisposition(String filename, String type) {
        String clean = sanitizeFilename(filename, "document");
        String asciiFallback = clean.replaceAll("[^\\x20-\\x7E]", "_").replaceAll("[\"\\\\]", "_");
        String encoded = URLEncoder.encode(clean, StandardCharsets.UTF_8).replace("+", "%20");
        return type + "; filename=\"" + asciiFallback + "\"; filename*=UTF-8''" + encoded;
    }

    public static Path resolveContainedPath(Path baseDir, String storageKey) {
        if (storageKey == null || storageKey.isBlank()
                || storageKey.contains("\0")
                || storageKey.contains("/")
                || storageKey.contains("\\")
                || storageKey.contains("..")) {
            throw new SecurityException("Invalid storage key.");
        }
        Path normalizedBase = baseDir.toAbsolutePath().normalize();
        Path resolved = normalizedBase.resolve(storageKey).normalize();
        if (!resolved.startsWith(normalizedBase)) {
            throw new SecurityException("Path traversal attempt blocked.");
        }
        return resolved;
    }

    public static boolean isValidLanguageCode(String code) {
        return code != null && BCP47.matcher(code.trim()).matches();
    }
}
