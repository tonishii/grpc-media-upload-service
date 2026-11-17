package com.mediaupload.producer;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/** Settings read from config.properties (falls back to defaults when a key or the file is missing). */
public record ProducerConfig(
        String serverHost,
        int serverPort,
        int defaultProducerCount,
        String inputDir,
        String folderPrefix,
        int maxRetries,
        long retryBackoffMs,
        long uploadTimeoutSeconds) {

    public static ProducerConfig load() {
        Properties props = new Properties();
        try (InputStream in = ProducerConfig.class.getClassLoader().getResourceAsStream("config.properties")) {
            if (in != null) {
                props.load(in);
            } else {
                System.out.println("config.properties not found on classpath, using defaults.");
            }
        } catch (IOException e) {
            System.err.println("Failed to load config.properties: " + e.getMessage() + " (using defaults)");
        }

        return new ProducerConfig(
                props.getProperty("server.host", "localhost").trim(),
                intProp(props, "server.port", 50052, 1),
                intProp(props, "producer.worker.count", 3, 1),
                props.getProperty("producer.input.dir", "data").trim(),
                props.getProperty("producer.folder.prefix", "folder_").trim(),
                intProp(props, "producer.upload.max.retries", 3, 0),
                intProp(props, "producer.upload.retry.backoff.ms", 1000, 0),
                intProp(props, "producer.upload.timeout.seconds", 300, 1));
    }

    private static int intProp(Properties props, String key, int def, int min) {
        String raw = props.getProperty(key);
        if (raw == null || raw.isBlank()) {
            return def;
        }
        try {
            int value = Integer.parseInt(raw.trim());
            if (value < min) {
                System.err.println("Invalid value for " + key + " (" + value + "), using default " + def);
                return def;
            }
            return value;
        } catch (NumberFormatException e) {
            System.err.println("Invalid number for " + key + " ('" + raw + "'), using default " + def);
            return def;
        }
    }
}
