package com.mediaupload.producer;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Scanner;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Producer CLI.
 *
 * <pre>
 *   -p, --producers N   number of producer threads (each reads its own folder)
 * </pre>
 * If -p is omitted the user is prompted; pressing enter uses producer.worker.count from config.properties.
 * (c and q belong to the consumer, see its Driver.)
 */
public class Driver {

    public static void main(String[] args) throws InterruptedException {
        ProducerConfig config = ProducerConfig.load();

        Integer p;
        try {
            p = parseArgs(args);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            printUsage(config);
            System.exit(1);
            return;
        }
        if (p == null) {
            p = promptForProducers(config.defaultProducerCount());
        }

        System.out.println("Connecting to gRPC server at " + config.serverHost() + ":" + config.serverPort()
                + " with " + p + " producer thread(s)...");

        ManagedChannel channel = ManagedChannelBuilder.forAddress(config.serverHost(), config.serverPort())
                .usePlaintext()
                .build();

        AtomicInteger threadNo = new AtomicInteger(1);
        ExecutorService executor = Executors.newFixedThreadPool(p, r -> new Thread(r, "producer-" + threadNo.getAndIncrement()));

        // Ctrl+C: stop the workers and close the channel instead of dying mid-upload
        Thread hook = new Thread(() -> {
            executor.shutdownNow();
            channel.shutdownNow();
        });
        Runtime.getRuntime().addShutdownHook(hook);

        List<Future<Task.Summary>> futures = new ArrayList<>();
        try {
            // assign a specific folder to each thread
            for (int i = 1; i <= p; i++) {
                String folderPath = config.inputDir() + "/" + config.folderPrefix() + i;

                // create the input folder if it doesn't exist
                try {
                    Files.createDirectories(Paths.get(folderPath));
                } catch (IOException e) {
                    System.err.println("Could not create directory: " + folderPath + " (" + e.getMessage() + ")");
                }

                futures.add(executor.submit(new Task(channel, folderPath, i, config)));
            }

            // channel must outlive the producer threads, so wait for them before shutting it down
            executor.shutdown();
            while (!executor.awaitTermination(1, TimeUnit.MINUTES)) {
                System.out.println("Waiting for producer threads...");
            }
        } finally {
            Runtime.getRuntime().removeShutdownHook(hook);
            executor.shutdownNow();
            channel.shutdown();
            if (!channel.awaitTermination(5, TimeUnit.SECONDS)) {
                channel.shutdownNow();
            }
        }

        printSummary(futures);
    }

    /** Returns p if given, null if not given. Throws IllegalArgumentException on bad input. */
    static Integer parseArgs(String[] args) {
        Integer p = null;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (arg.isBlank()) {
                continue;
            }
            String value;
            if (arg.equals("-p") || arg.equals("--producers")) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("Missing value for " + arg);
                }
                value = args[++i];
            } else if (arg.startsWith("--producers=")) {
                value = arg.substring("--producers=".length());
            } else if (arg.startsWith("-p=")) {
                value = arg.substring(3);
            } else if (arg.equals("-h") || arg.equals("--help")) {
                printUsage(ProducerConfig.load());
                System.exit(0);
                return null;
            } else {
                throw new IllegalArgumentException("Unknown argument: " + arg);
            }
            p = validate(value);
        }
        return p;
    }

    private static int validate(String value) {
        try {
            int n = Integer.parseInt(value.trim());
            if (n < 1) {
                throw new IllegalArgumentException("p must be at least 1 (got " + n + ")");
            }
            return n;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("p must be a whole number (got '" + value + "')");
        }
    }

    private static int promptForProducers(int defaultValue) {
        Scanner scanner = new Scanner(System.in);
        while (true) {
            System.out.print("Enter number of producer threads (p) [default " + defaultValue + "]: ");
            String line;
            try {
                line = scanner.nextLine().trim();
            } catch (NoSuchElementException e) {
                // stdin closed (e.g. piped / non-interactive): use the config default
                System.out.println();
                return defaultValue;
            }
            if (line.isEmpty()) {
                return defaultValue;
            }
            try {
                return validate(line);
            } catch (IllegalArgumentException e) {
                System.out.println(e.getMessage() + ". Try again.");
            }
        }
    }

    private static void printSummary(List<Future<Task.Summary>> futures) {
        int uploaded = 0, dropped = 0, failed = 0;
        System.out.println("\n===== Producer summary =====");
        for (Future<Task.Summary> f : futures) {
            try {
                Task.Summary s = f.get();
                System.out.printf("Thread %d: uploaded=%d dropped=%d failed=%d%n",
                        s.threadId(), s.uploaded(), s.dropped(), s.failed());
                uploaded += s.uploaded();
                dropped += s.dropped();
                failed += s.failed();
            } catch (ExecutionException e) {
                System.err.println("A producer thread crashed: " + e.getCause());
            } catch (InterruptedException | java.util.concurrent.CancellationException e) {
                System.err.println("A producer thread was cancelled before finishing.");
            }
        }
        System.out.printf("Total: uploaded=%d dropped=%d failed=%d%n", uploaded, dropped, failed);
        System.out.println("All producer threads finished.");
    }

    private static void printUsage(ProducerConfig config) {
        System.out.println("Usage: producer [-p <producer threads>]");
        System.out.println("  -p, --producers N   number of producer threads (default from config: "
                + config.defaultProducerCount() + ")");
        System.out.println("Each thread n uploads the .mp4 files in " + config.inputDir() + "/" + config.folderPrefix() + "n");
    }
}
