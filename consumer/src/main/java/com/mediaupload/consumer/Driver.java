package com.mediaupload.consumer;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.HashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Scanner;

/**
 * Consumer CLI.
 *
 * <pre>
 *   -c, --consumers N   number of consumer threads   (consumer.worker.count)
 *   -q, --queue N       max queue length             (consumer.queue.capacity)
 * </pre>
 * Anything not given is prompted for; pressing enter keeps the value from application.properties.
 */
@SpringBootApplication
public class Driver {
  public static void main(String[] args) {
    Integer c = null;
    Integer q = null;
    try {
      for (int i = 0; i < args.length; i++) {
        String a = args[i];
        if (a.isBlank()) continue;
        if (a.equals("-c") || a.equals("--consumers")) {
          c = positive(next(args, ++i, a), "c");
        } else if (a.startsWith("--consumers=")) {
          c = positive(a.substring("--consumers=".length()), "c");
        } else if (a.equals("-q") || a.equals("--queue")) {
          q = positive(next(args, ++i, a), "q");
        } else if (a.startsWith("--queue=")) {
          q = positive(a.substring("--queue=".length()), "q");
        } else {
          System.err.println("Unknown argument: " + a);
          System.err.println("Usage: consumer [-c <consumer threads>] [-q <max queue length>]");
          System.exit(1);
        }
      }
    } catch (IllegalArgumentException e) {
      System.err.println(e.getMessage());
      System.exit(1);
    }

    Scanner scanner = new Scanner(System.in);
    if (c == null) c = prompt(scanner, "Enter number of consumer threads (c)", "consumer.worker.count");
    if (q == null) q = prompt(scanner, "Enter max queue length (q)", "consumer.queue.capacity");

    SpringApplication app = new SpringApplication(Driver.class);
    Map<String, Object> overrides = new HashMap<>();
    if (c != null) overrides.put("consumer.worker.count", c);
    if (q != null) overrides.put("consumer.queue.capacity", q);
    // passed as --key=value so they take precedence over application.properties
    String[] springArgs = new String[overrides.size()];
    int n = 0;
    for (Map.Entry<String, Object> e : overrides.entrySet()) {
      springArgs[n++] = "--" + e.getKey() + "=" + e.getValue();
    }
    app.run(springArgs);
  }

  private static String next(String[] args, int i, String flag) {
    if (i >= args.length) throw new IllegalArgumentException("Missing value for " + flag);
    return args[i];
  }

  private static int positive(String v, String name) {
    try {
      int n = Integer.parseInt(v.trim());
      if (n < 1) throw new IllegalArgumentException(name + " must be at least 1 (got " + n + ")");
      return n;
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException(name + " must be a whole number (got '" + v + "')");
    }
  }

  /** Returns null when the user presses enter (or stdin is closed) so the properties-file value is used. */
  private static Integer prompt(Scanner scanner, String label, String propertyKey) {
    while (true) {
      System.out.print(label + " [enter = value of " + propertyKey + " in application.properties]: ");
      String line;
      try {
        line = scanner.nextLine().trim();
      } catch (NoSuchElementException e) {
        System.out.println();
        return null;
      }
      if (line.isEmpty()) return null;
      try {
        return positive(line, propertyKey);
      } catch (IllegalArgumentException e) {
        System.out.println(e.getMessage() + ". Try again.");
      }
    }
  }
}
