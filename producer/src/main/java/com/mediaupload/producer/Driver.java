package com.mediaupload.producer;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Properties;
import java.util.Scanner;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class Driver {
  public static void main(String[] args) throws InterruptedException {
    Properties props = new Properties();

    // read values from config
    try (InputStream input = Driver.class.getClassLoader().getResourceAsStream("config.properties")) {
      if (input != null) {
        props.load(input);
      } else {
        System.out.println("config.properties not found on classpath, using defaults.");
      }
    } catch (IOException e) {
      System.err.println("Failed to load config.properties: " + e.getMessage());
    }

    String serverAddress = props.getProperty("server.host", "localhost");
    int serverPort = Integer.parseInt(props.getProperty("server.port", "3636"));
    int defaultWorkerCount = Integer.parseInt(props.getProperty("producer.worker.count", "3"));

    try (Scanner scanner = new Scanner(System.in)) {
      System.out.print("Enter number of producer threads (p) [default " + defaultWorkerCount + "]: ");

      String inputStr = scanner.nextLine().trim();
      int p = inputStr.isEmpty() ? defaultWorkerCount : Integer.parseInt(inputStr);

      System.out.println("Connecting to gRPC server at " + serverAddress + ":" + serverPort + " with " + p + " threads...");

      // 1. create gRPC Channel using config port
      ManagedChannel channel = ManagedChannelBuilder.forAddress(serverAddress, serverPort)
              .usePlaintext()
              .build();

      ExecutorService executor = Executors.newFixedThreadPool(p);

      String baseDir = "data";

      // 2. assign a specific folder to each thread
      for (int i = 1; i <= p; i++) {
        String folderPath = baseDir + "/folder_" + i;

        // create the input folder if it doesn't exist
        try {
          Files.createDirectories(Paths.get(folderPath));
        } catch (IOException e) {
          System.err.println("Could not create directory: " + folderPath);
        }

        executor.submit(new Task(channel, folderPath, i));
      }

      // had to fix this cuz grpc channel was being shutdown before the producer threads finish
      executor.shutdown();

      try {
        while (!executor.awaitTermination(1, TimeUnit.MINUTES)) {
          System.out.println("Waiting for producer threads...");
        }
      } finally {
        channel.shutdown();
        channel.awaitTermination(5, TimeUnit.SECONDS);
      }
    } catch (NumberFormatException e) {
      e.printStackTrace();
    }
    System.out.println("All producer threads finished.");
  }
}
