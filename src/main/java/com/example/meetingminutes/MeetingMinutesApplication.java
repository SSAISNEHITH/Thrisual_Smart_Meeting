package com.example.meetingminutes;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

import java.io.BufferedReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@ConfigurationPropertiesScan
public class MeetingMinutesApplication {

    public static void main(String[] args) {
        loadDotEnvIfPresent();
        SpringApplication.run(MeetingMinutesApplication.class, args);
    }

    /**
     * Loads optional gitignored .env from working directory or project root next to target/*.jar.
     * Runs only in main() so automated @SpringBootTest runs remain completely isolated.
     * Never overrides explicit OS environment variables or JVM -D properties, and never logs values.
     */
    private static void loadDotEnvIfPresent() {
        List<Path> candidates = new ArrayList<>();
        candidates.add(Path.of(".env").toAbsolutePath().normalize());
        try {
            URI location = MeetingMinutesApplication.class.getProtectionDomain().getCodeSource().getLocation().toURI();
            String raw = location.toString();
            // Handle Spring Boot nested JAR URI: jar:nested:/.../target/app.jar/!BOOT-INF/classes/!/
            if (raw.startsWith("jar:")) {
                int excl = raw.indexOf('!');
                String inner = (excl > 4) ? raw.substring(4, excl) : raw.substring(4);
                if (inner.startsWith("nested:")) inner = inner.substring("nested:".length());
                if (inner.startsWith("file:")) {
                    Path jarPath = Path.of(URI.create(inner));
                    Path dir = jarPath.getParent();
                    if (dir != null) {
                        candidates.add(dir.resolve(".env").normalize());
                        if (dir.getParent() != null) {
                            candidates.add(dir.getParent().resolve(".env").normalize());
                        }
                    }
                }
            } else if ("file".equalsIgnoreCase(location.getScheme())) {
                Path p = Path.of(location);
                Path dir = Files.isDirectory(p) ? p : p.getParent();
                for (int i = 0; i < 4 && dir != null; i++) {
                    candidates.add(dir.resolve(".env").normalize());
                    dir = dir.getParent();
                }
            }
        } catch (Exception ignored) {
            // Fall back to cwd/.env only
        }

        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate) && Files.isReadable(candidate)) {
                applyEnvFile(candidate);
                return;
            }
        }
    }

    private static void applyEnvFile(Path envFile) {
        try (BufferedReader reader = Files.newBufferedReader(envFile, StandardCharsets.UTF_8)) {
            String line;
            boolean first = true;
            while ((line = reader.readLine()) != null) {
                if (first && !line.isEmpty() && line.charAt(0) == '\uFEFF') {
                    line = line.substring(1);
                }
                first = false;
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                int eq = trimmed.indexOf('=');
                if (eq <= 0) continue;
                String key = trimmed.substring(0, eq).trim();
                String val = trimmed.substring(eq + 1).trim();
                if (val.length() >= 2 && ((val.startsWith("\"") && val.endsWith("\""))
                        || (val.startsWith("'") && val.endsWith("'")))) {
                    val = val.substring(1, val.length() - 1);
                }
                if (key.isEmpty() || val.isEmpty()) continue;
                if (System.getenv(key) == null && System.getProperty(key) == null) {
                    System.setProperty(key, val);
                }
            }
        } catch (Exception ignored) {
            // Do not crash or leak sensitive file contents
        }
    }
}
