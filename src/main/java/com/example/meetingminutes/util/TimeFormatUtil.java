package com.example.meetingminutes.util;

public final class TimeFormatUtil {

    private TimeFormatUtil() {}

    public static String formatMs(long ms) {
        long totalSeconds = Math.max(0L, ms / 1000L);
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0) {
            return String.format("%02d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format("%02d:%02d", minutes, seconds);
    }

    public static String formatDurationSeconds(Double seconds) {
        if (seconds == null || !Double.isFinite(seconds) || seconds < 0) {
            return "Not specified";
        }
        return formatMs(Math.round(seconds * 1000.0));
    }
}
