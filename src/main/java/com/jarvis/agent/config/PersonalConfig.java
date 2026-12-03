package com.jarvis.agent.config;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;

public final class PersonalConfig {

    private static final Path CONFIG_FILE =
            Path.of("config.local.properties")
                    .toAbsolutePath()
                    .normalize();

    private static final Properties CONFIG = loadConfig();

    private PersonalConfig() {
    }

    private static Properties loadConfig() {

        Properties properties = new Properties();

        if (!Files.isRegularFile(CONFIG_FILE)) {
            return properties;
        }

        try (Reader reader = Files.newBufferedReader(
                CONFIG_FILE,
                StandardCharsets.UTF_8)) {

            properties.load(reader);

        } catch (Exception e) {

            properties.clear();

            System.err.println(
                    "MAX: Unable to load personal configuration."
            );
        }

        return properties;
    }

    public static String get(
            String key,
            String defaultValue) {

        return CONFIG.getProperty(
                key,
                defaultValue
        ).trim();
    }

    public static String englishName() {

        return get("user.name.english", "");
    }

    public static String teluguName() {

        return get(
                "user.name.telugu",
                englishName()
        );
    }

    public static String[] teluguAliases() {

        return Arrays.stream(
                get("user.name.telugu.aliases", "")
                        .split(",")
        )
                .map(String::trim)
                .filter(value -> !value.isBlank())
                .distinct()
                .toArray(String[]::new);
    }

    public static String teluguPronunciation() {

        return get(
                "user.pronunciation.telugu",
                teluguName()
        );
    }

    public static String englishPronunciation() {

        return get(
                "user.pronunciation.english",
                ""
        );
    }

    public static String preferredAddress() {

        return get("user.address", "buddy");
    }
}