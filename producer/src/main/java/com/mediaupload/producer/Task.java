package com.mediaupload.producer;

import com.google.protobuf.ByteString;
import com.mediaupload.grpc.MediaUploadServiceGrpc;
import com.mediaupload.grpc.UploadRequest;
import com.mediaupload.grpc.UploadResponse;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.StreamObserver;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** One producer thread: compresses and uploads every .mp4 in its own folder. */
public class Task implements Callable<Task.Summary> {

    /** Per-thread totals, printed by the Driver at the end. */
    public record Summary(int threadId, int uploaded, int dropped, int failed) {
        public int total() {
            return uploaded + dropped + failed;
        }
    }

    private static final int CHUNK_SIZE = 1024 * 1024; // 1 MB chunks

    private final ManagedChannel channel;
    private final String folderPath;
    private final int threadId;
    private final ProducerConfig config;

    public Task(ManagedChannel channel, String folderPath, int threadId, ProducerConfig config) {
        this.channel = channel;
        this.folderPath = folderPath;
        this.threadId = threadId;
        this.config = config;
    }

    @Override
    public Summary call() {
        int uploaded = 0, dropped = 0, failed = 0;

        File folder = new File(folderPath);
        if (!folder.exists() || !folder.isDirectory()) {
            log("Folder not found -> " + folderPath);
            return new Summary(threadId, 0, 0, 0);
        }

        File[] files = folder.listFiles((dir, name) -> name.toLowerCase().endsWith(".mp4"));
        if (files == null || files.length == 0) {
            log("No videos found in -> " + folderPath);
            return new Summary(threadId, 0, 0, 0);
        }
        Arrays.sort(files, Comparator.comparing(File::getName));

        for (File file : files) {
            if (Thread.currentThread().isInterrupted()) {
                log("Interrupted, stopping before " + file.getName());
                break;
            }

            if (file.length() == 0) {
                logErr("Skipping empty file: " + file.getName());
                failed++;
                continue;
            }

            File compressedFile = null;
            UploadResult result = UploadResult.FAILED;
            try {
                // compress first then upload
                compressedFile = compressVideo(file);
                result = uploadWithRetry(compressedFile, file.getName());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log("Interrupted while processing " + file.getName());
                break;
            } catch (IOException e) {
                logErr("Compression failed for " + file.getName() + " - " + e.getMessage());
            } catch (RuntimeException e) {
                // never let one bad file kill the whole thread
                logErr("Unexpected error on " + file.getName() + " - " + e);
            } finally {
                // delete temp file
                if (compressedFile != null && compressedFile.exists() && !compressedFile.delete()) {
                    logErr("Failed to delete temporary file: " + compressedFile.getName());
                }
            }

            switch (result) {
                case UPLOADED -> uploaded++;
                case DROPPED -> dropped++;
                case FAILED -> failed++;
            }
        }

        return new Summary(threadId, uploaded, dropped, failed);
    }

    private File compressVideo(File file) throws IOException, InterruptedException {

        // create temp file
        File output = File.createTempFile("compressed-", ".mp4");

        Process process = null;
        boolean success = false;

        try {
            // just a simple compression command, lower crf if u want higher quality or smth
            // -nostdin: otherwise ffmpeg reads System.in (shared with the CLI) when several run at once
            ProcessBuilder pb = new ProcessBuilder(
                    "ffmpeg",
                    "-nostdin",
                    "-y",
                    "-i", file.getAbsolutePath(),
                    "-c:v", "libx264",
                    "-preset", "veryfast",
                    "-crf", "28",
                    "-movflags", "+faststart",
                    output.getAbsolutePath()
            );

            pb.inheritIO();

            process = pb.start();
            int exitCode = process.waitFor();

            if (exitCode != 0 || output.length() == 0) {
                throw new IOException("FFmpeg compression failed with exit code " + exitCode);
            }

            long originalSize = file.length();
            long compressedSize = output.length();

            log("Compressed: " + file.getName());
            System.out.println("Original size: " + originalSize + " bytes");
            System.out.println("Compressed size: " + compressedSize + " bytes");

            if (originalSize > 0) {
                double reduction = ((double) (originalSize - compressedSize) / originalSize) * 100;
                System.out.printf("Size reduction: %.2f%%%n", reduction);
            }

            success = true;
            return output;
        } catch (InterruptedException e) {
            if (process != null) {
                process.destroyForcibly();
            }
            throw e;
        } finally {
            if (!success && output.exists() && !output.delete()) {
                logErr("Could not delete failed compression output: " + output.getAbsolutePath());
            }
        }
    }

    /** Retries only transient failures; a queue-full drop is final. */
    private UploadResult uploadWithRetry(File file, String origName) throws InterruptedException {
        int attempts = config.maxRetries() + 1;

        for (int attempt = 1; attempt <= attempts; attempt++) {
            Attempt outcome = uploadFile(file, origName);

            if (outcome.result != null) {
                return outcome.result;
            }

            // transient failure
            if (attempt < attempts) {
                long backoff = config.retryBackoffMs() * (1L << (attempt - 1));
                logErr("Upload of " + origName + " failed (" + outcome.error + "), retry "
                        + attempt + "/" + config.maxRetries() + " in " + backoff + " ms");
                Thread.sleep(backoff);
            } else {
                logErr("Upload of " + origName + " failed after " + attempts + " attempt(s): " + outcome.error);
            }
        }
        return UploadResult.FAILED;
    }

    /** result == null means "transient failure, caller may retry". */
    private record Attempt(UploadResult result, String error) {
    }

    private Attempt uploadFile(File file, String origName) throws InterruptedException {
        MediaUploadServiceGrpc.MediaUploadServiceStub asyncStub = MediaUploadServiceGrpc.newStub(channel)
                .withDeadlineAfter(config.uploadTimeoutSeconds(), TimeUnit.SECONDS);
        CountDownLatch finishLatch = new CountDownLatch(1);
        AtomicReference<UploadResponse> response = new AtomicReference<>();
        AtomicReference<Throwable> error = new AtomicReference<>();

        StreamObserver<UploadResponse> responseObserver = new StreamObserver<>() {
            @Override
            public void onNext(UploadResponse value) {
                response.set(value);
            }

            @Override
            public void onError(Throwable t) {
                error.set(t);
                finishLatch.countDown();
            }

            @Override
            public void onCompleted() {
                finishLatch.countDown();
            }
        };

        StreamObserver<UploadRequest> requestObserver = asyncStub.uploadVideo(responseObserver);

        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] buffer = new byte[CHUNK_SIZE];
            int bytesRead;

            while ((bytesRead = fis.read(buffer)) != -1) {
                // stop sending if the server already ended the call (error / early reply)
                if (finishLatch.getCount() == 0) {
                    break;
                }
                waitUntilReady(requestObserver, finishLatch);
                if (finishLatch.getCount() == 0) {
                    break;
                }

                requestObserver.onNext(UploadRequest.newBuilder()
                        .setFilename(origName)
                        .setChunk(ByteString.copyFrom(buffer, 0, bytesRead))
                        .build());
            }
        } catch (IOException e) {
            // local read problem: not worth retrying
            requestObserver.onError(e);
            return new Attempt(UploadResult.FAILED, "could not read file: " + e.getMessage());
        } catch (InterruptedException e) {
            requestObserver.onError(e);
            throw e;
        } catch (RuntimeException e) {
            // call already closed/cancelled underneath us; the real cause arrives via responseObserver
            if (finishLatch.getCount() != 0) {
                requestObserver.onError(e);
                return new Attempt(null, e.toString());
            }
        }

        if (finishLatch.getCount() != 0) {
            try {
                requestObserver.onCompleted();
            } catch (RuntimeException ignored) {
                // call already finished
            }
        }

        // the call deadline guarantees this eventually fires, so no need for a separate timeout
        finishLatch.await();

        Throwable t = error.get();
        if (t != null) {
            Status status = Status.fromThrowable(t);
            return switch (status.getCode()) {
                case UNAVAILABLE, DEADLINE_EXCEEDED -> new Attempt(null, status.getCode() + ": " + status.getDescription());
                default -> {
                    logErr("Upload of " + origName + " failed: " + status.getCode() + " " + status.getDescription());
                    yield new Attempt(UploadResult.FAILED, status.toString());
                }
            };
        }

        UploadResponse r = response.get();
        if (r == null) {
            logErr("No response from server for " + origName);
            return new Attempt(UploadResult.FAILED, "no response");
        }
        if (r.getSuccess()) {
            log("Uploaded " + origName + " -> " + r.getMessage());
            return new Attempt(UploadResult.UPLOADED, null);
        }
        // success=false is how the consumer reports a dropped video (queue full)
        logErr("DROPPED " + origName + " -> " + r.getMessage());
        return new Attempt(UploadResult.DROPPED, r.getMessage());
    }

    /** Simple flow control so a slow consumer doesn't make us buffer the whole file in memory. */
    private void waitUntilReady(StreamObserver<UploadRequest> observer, CountDownLatch finishLatch)
            throws InterruptedException {
        if (observer instanceof ClientCallStreamObserver<UploadRequest> call) {
            while (!call.isReady() && finishLatch.getCount() != 0) {
                Thread.sleep(10);
            }
        }
    }

    private void log(String msg) {
        System.out.println("Thread " + threadId + ": " + msg);
    }

    private void logErr(String msg) {
        System.err.println("Thread " + threadId + ": " + msg);
    }
}
