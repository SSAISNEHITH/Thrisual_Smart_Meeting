package com.example.meetingminutes.util;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/**
 * Pure-Java magic-byte sniffing for safe audio upload validation.
 * Rejects empty files, executables, scripts, PDFs, ZIPs, HTML/SVG, and unknown binary formats.
 */
public final class AudioMagicBytes {

    public record DetectionResult(boolean valid, String mimeType, String extension, Double wavDurationSeconds, String error) {}

    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            ".webm", ".wav", ".mp3", ".ogg", ".oga", ".opus",
            ".m4a", ".mp4", ".aac", ".flac", ".mkv", ".mov"
    );

    private static final Set<String> MP4_BRANDS = Set.of(
            "M4A ", "M4B ", "isom", "iso2", "mp41", "mp42", "qt  ", "dash", "3gp4", "3gp5", "3gp6"
    );

    private AudioMagicBytes() {}

    public static DetectionResult validateFile(Path filePath, String originalFilename, long maxBytes) throws IOException {
        String ext = extractExtension(originalFilename);
        if (!ext.isEmpty() && !ALLOWED_EXTENSIONS.contains(ext)) {
            return new DetectionResult(false, null, null, null,
                    "Unsupported file extension \"" + ext + "\". Supported: WAV, MP3, WebM, OGG, Opus, M4A, MP4, AAC, FLAC.");
        }

        long size = Files.size(filePath);
        if (size == 0) {
            return new DetectionResult(false, null, null, null, "Audio file is empty.");
        }
        if (size < 64) {
            return new DetectionResult(false, null, null, null, "Audio file is too small or corrupted to contain valid audio.");
        }
        if (size > maxBytes) {
            return new DetectionResult(false, null, null, null, "Audio file exceeds the maximum allowed size.");
        }

        byte[] header = new byte[128];
        int read;
        try (InputStream in = Files.newInputStream(filePath)) {
            read = in.read(header);
        }
        if (read < 12) {
            return new DetectionResult(false, null, null, null, "Unable to read audio file header.");
        }

        if (hasDangerousSignature(header, read)) {
            return new DetectionResult(false, null, null, null, "File content rejected: non-audio file signature detected.");
        }

        String[] detected = detectFormat(header, read);
        if (detected == null) {
            return new DetectionResult(false, null, null, null,
                    "File content does not match a supported audio format (WAV, MP3, WebM, OGG, Opus, M4A, MP4, AAC, FLAC).");
        }

        Double wavDuration = null;
        if ("audio/wav".equals(detected[0])) {
            wavDuration = parseWavDuration(filePath, size);
        }
        return new DetectionResult(true, detected[0], detected[1], wavDuration, null);
    }

    private static String extractExtension(String filename) {
        if (filename == null) return "";
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) return "";
        return filename.substring(dot).toLowerCase();
    }

    private static boolean startsWithAscii(byte[] buf, int len, String text, int offset) {
        byte[] bytes = text.getBytes(StandardCharsets.US_ASCII);
        if (len < offset + bytes.length) return false;
        for (int i = 0; i < bytes.length; i++) {
            if (buf[offset + i] != bytes[i]) return false;
        }
        return true;
    }

    private static boolean hasDangerousSignature(byte[] buf, int len) {
        if (len >= 2 && buf[0] == 0x4D && buf[1] == 0x5A) return true; // PE / EXE
        if (len >= 4 && buf[0] == 0x7F && buf[1] == 0x45 && buf[2] == 0x4C && buf[3] == 0x46) return true; // ELF
        if (startsWithAscii(buf, len, "%PDF", 0)) return true;
        if (len >= 4 && buf[0] == 'P' && buf[1] == 'K' && buf[2] == 0x03 && buf[3] == 0x04) return true;
        if (startsWithAscii(buf, len, "#!", 0)) return true;
        String head = new String(buf, 0, Math.min(len, 64), StandardCharsets.UTF_8).stripLeading().toLowerCase();
        return head.startsWith("<!doctype")
                || head.startsWith("<html")
                || head.startsWith("<svg")
                || head.startsWith("<script")
                || head.startsWith("<?xml");
    }

    private static String[] detectFormat(byte[] buf, int len) {
        if (startsWithAscii(buf, len, "RIFF", 0) && startsWithAscii(buf, len, "WAVE", 8)) {
            return new String[]{"audio/wav", ".wav"};
        }
        if (startsWithAscii(buf, len, "OggS", 0)) {
            return new String[]{"audio/ogg", ".ogg"};
        }
        if (startsWithAscii(buf, len, "fLaC", 0)) {
            return new String[]{"audio/flac", ".flac"};
        }
        if ((buf[0] & 0xFF) == 0x1A && (buf[1] & 0xFF) == 0x45 && (buf[2] & 0xFF) == 0xDF && (buf[3] & 0xFF) == 0xA3) {
            return new String[]{"audio/webm", ".webm"};
        }
        if (startsWithAscii(buf, len, "ID3", 0)) {
            return new String[]{"audio/mpeg", ".mp3"};
        }
        int b0 = buf[0] & 0xFF;
        int b1 = buf[1] & 0xFF;
        if (b0 == 0xFF && (b1 == 0xFB || b1 == 0xF3 || b1 == 0xF2 || b1 == 0xFA || b1 == 0xE3)) {
            return new String[]{"audio/mpeg", ".mp3"};
        }
        if (b0 == 0xFF && (b1 == 0xF1 || b1 == 0xF9)) {
            return new String[]{"audio/aac", ".aac"};
        }
        if (startsWithAscii(buf, len, "ftyp", 4) && len >= 12) {
            String brand = new String(buf, 8, 4, StandardCharsets.US_ASCII);
            if (MP4_BRANDS.contains(brand) || brand.startsWith("mp4") || brand.startsWith("M4") || brand.startsWith("iso")) {
                return new String[]{"audio/mp4", ".m4a"};
            }
        }
        return null;
    }

    private static Double parseWavDuration(Path filePath, long fileSize) {
        int toRead = (int) Math.min(fileSize, 4096);
        byte[] buf = new byte[toRead];
        try (InputStream in = Files.newInputStream(filePath)) {
            int n = in.read(buf);
            if (n < 44) return null;
            if (!startsWithAscii(buf, n, "RIFF", 0) || !startsWithAscii(buf, n, "WAVE", 8)) return null;

            ByteBuffer bb = ByteBuffer.wrap(buf, 0, n).order(ByteOrder.LITTLE_ENDIAN);
            int offset = 12;
            long byteRate = 0;
            long dataSize = 0;

            while (offset + 8 <= n) {
                String chunkId = new String(buf, offset, 4, StandardCharsets.US_ASCII);
                long chunkSize = Integer.toUnsignedLong(bb.getInt(offset + 4));
                if ("fmt ".equals(chunkId) && offset + 24 <= n) {
                    byteRate = Integer.toUnsignedLong(bb.getInt(offset + 16));
                } else if ("data".equals(chunkId)) {
                    dataSize = (chunkSize == 0xFFFFFFFFL || chunkSize == 0L)
                            ? Math.max(0L, fileSize - (offset + 8L))
                            : chunkSize;
                    break;
                }
                if (chunkSize == 0 || offset + 8L + chunkSize > n) break;
                offset += 8 + (int) chunkSize + (int) (chunkSize % 2);
            }

            if (byteRate > 0 && dataSize > 0) {
                double dur = (double) dataSize / (double) byteRate;
                if (Double.isFinite(dur) && dur > 0 && dur < 86400 * 7) {
                    return Math.round(dur * 100.0) / 100.0;
                }
            }
            return null;
        } catch (IOException e) {
            return null;
        }
    }
}
