package com.mediaupload.consumer.service;

import com.google.protobuf.ByteString;
import com.mediaupload.grpc.MediaUploadServiceGrpc;
import com.mediaupload.grpc.UploadRequest;
import com.mediaupload.grpc.UploadResponse;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

@Service
public class MediaUploadServiceImpl extends MediaUploadServiceGrpc.MediaUploadServiceImplBase {
    private final Path storageDirectory;
    private final int queueCapacity;
    private final int workerCount;

    // Bounded queue (capacity = q) holding uploaded videos waiting to be written by consumer threads
    private final BlockingQueue<VideoUploadTask> uploadQueue;

    // Fixed thread pool of consumer worker threads (size = c)
    private final ExecutorService consumerWorkerPool;

    // Tracks filenames currently being written so two consumer threads don't corrupt the same file
    private final Set<String> activeFileWrites = ConcurrentHashMap.newKeySet();

    /**
     * Represents a single uploaded video sitting in the bounded queue.
     */
    private static class VideoUploadTask {
        private final String filename;
        private final List<ByteString> chunks;

        public VideoUploadTask(String filename, List<ByteString> chunks) {
            this.filename = filename;
            this.chunks = chunks;
        }

        public String getFilename() {
            return filename;
        }

        public List<ByteString> getChunks() {
            return chunks;
        }
    }

    public MediaUploadServiceImpl(
        @Value("${consumer.storage.directory:./data/videos}") String storageDirPath,
        @Value("${consumer.queue.capacity:10}") int queueCapacity,
        @Value("${consumer.worker.count:3}") int workerCount) throws IOException {
        this.storageDirectory = Paths.get(storageDirPath);
        this.queueCapacity = queueCapacity;
        this.workerCount = workerCount;

        if (!Files.exists(this.storageDirectory)) {
            Files.createDirectories(this.storageDirectory);
        }

        // 1. Initialize the bounded queue with capacity 'q' from application.properties
        this.uploadQueue = new ArrayBlockingQueue<>(this.queueCapacity);

        // 2. Initialize the consumer thread pool with 'c' threads from application.properties
        this.consumerWorkerPool = Executors.newFixedThreadPool(this.workerCount);
    }

    @PostConstruct
    public void startConsumerWorkers() {
        System.out.println("Initializing Consumer Service with c=" + workerCount
                + " consumer threads and q=" + queueCapacity + " max queue capacity.");

        // Spawn 'c' consumer worker threads that continuously pull tasks from the bounded queue
        for (int i = 1; i <= workerCount; i++) {
            final int workerId = i;
            consumerWorkerPool.submit(() -> runConsumerWorker(workerId));
        }
    }

    private void runConsumerWorker(int workerId) {
        System.out.println("[Consumer-Worker-" + workerId + "] Started and waiting for queued videos.");
        while (!Thread.currentThread().isInterrupted()) {
            try {
                // Blocking call: waits until at least one video is available in the queue
                VideoUploadTask task = uploadQueue.take();

                System.out.println("[Consumer-Worker-" + workerId + "] Dequeued '" + task.getFilename()
                        + "' (Remaining in queue: " + uploadQueue.size() + "/" + queueCapacity + ")");

                saveVideoToDisk(workerId, task);

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                System.out.println("[Consumer-Worker-" + workerId + "] Interrupted, shutting down.");
                break;
            }
        }
    }

    private void saveVideoToDisk(int workerId, VideoUploadTask task) {
        String finalFilename = resolveFilenameCollision(task.getFilename());
        Path tempFilePath = storageDirectory.resolve(finalFilename + ".part");
        Path finalFilePath = storageDirectory.resolve(finalFilename);

        try {
            // Write all buffered chunks to a temporary .part file first
            try (OutputStream outputStream = Files.newOutputStream(tempFilePath,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING)) {
                for (ByteString chunk : task.getChunks()) {
                    chunk.writeTo(outputStream);
                }
            }

            // Atomically rename .part to the final .mp4 file so the GUI never reads a half-written file
            Files.move(tempFilePath, finalFilePath, StandardCopyOption.REPLACE_EXISTING);

            System.out.println("[Consumer-Worker-" + workerId + "] Successfully saved: " + finalFilename);

        } catch (IOException e) {
            System.err.println("[Consumer-Worker-" + workerId + "] Failed to save " + finalFilename + ": " + e.getMessage());
            try {
                Files.deleteIfExists(tempFilePath);
            } catch (IOException cleanupEx) {
                System.err.println("[Consumer-Worker-" + workerId + "] Failed to delete temp file: " + cleanupEx.getMessage());
            }
        } finally {
            activeFileWrites.remove(finalFilename);
        }
    }

    /**
     * Prevents two consumer threads from overwriting the exact same file simultaneously
     * if two producer folders contain a video with the same filename.
     */
    private synchronized String resolveFilenameCollision(String originalFilename) {
        String candidate = originalFilename;
        int counter = 1;
        while (activeFileWrites.contains(candidate)) {
            int dotIndex = originalFilename.lastIndexOf('.');
            if (dotIndex != -1) {
                candidate = originalFilename.substring(0, dotIndex) + "_" + counter + originalFilename.substring(dotIndex);
            } else {
                candidate = originalFilename + "_" + counter;
            }
            counter++;
        }
        activeFileWrites.add(candidate);
        return candidate;
    }

    @Override
    public StreamObserver<UploadRequest> uploadVideo(StreamObserver<UploadResponse> responseObserver) {
        return new StreamObserver<>() {
            private final List<ByteString> chunks = new ArrayList<>();
            private String filename = "unknown.mp4";
            private boolean isFailed = false;
            private boolean isRejectedQueueFull = false;

            @Override
            public void onNext(UploadRequest request) {
                if (isFailed || isRejectedQueueFull) return;

                try {
                    // On the first chunk, extract the sanitized filename and check if queue is already full
                    if (chunks.isEmpty()) {
                        filename = Paths.get(request.getFilename()).getFileName().toString();

                        // Fast check: if the bounded queue is already at capacity, drop immediately
                        // so we don't waste RAM buffering a video when the bucket is full
                        if (uploadQueue.remainingCapacity() == 0) {
                            isRejectedQueueFull = true;
                            System.err.println("[Queue-Full] Rejecting incoming stream early for '" + filename
                                    + "' (Queue: " + uploadQueue.size() + "/" + queueCapacity + ")");
                            return;
                        }
                    }

                    // Store incoming chunk in memory list (zero-copy ByteString reference)
                    chunks.add(request.getChunk());

                } catch (Exception e) {
                    isFailed = true;
                    chunks.clear();
                    System.err.println("Failed to write chunk for " + filename + ": " + e.getMessage());
                    responseObserver.onError(Status.INTERNAL.withDescription("Disk write error").withCause(e).asRuntimeException());
                }
            }

            @Override
            public void onError(Throwable t) {
                System.err.println("Upload stream cancelled or failed for '" + filename + "': " + t.getMessage());
                chunks.clear();
            }

            @Override
            public void onCompleted() {
                if (isFailed) return;

                // If the queue was already full when the first chunk arrived, notify producer and drop
                if (isRejectedQueueFull) {
                    chunks.clear();
                    notifyProducerQueueFull(responseObserver, filename);
                    return;
                }

                VideoUploadTask task = new VideoUploadTask(filename, new ArrayList<>(chunks));
                chunks.clear();

                // Leaky Bucket Enqueue: offer() attempts to insert immediately without blocking.
                // Returns true if inserted, or false if the bounded queue of capacity 'q' is full.
                boolean addedToQueue = uploadQueue.offer(task);

                if (!addedToQueue) {
                    System.err.println("[Queue-Full] Bounded queue full (" + queueCapacity
                            + "). Dropping video: " + filename);
                    notifyProducerQueueFull(responseObserver, filename);
                    return;
                }

                int currentSize = uploadQueue.size();
                System.out.println("[Queue-Accepted] Enqueued '" + filename
                        + "' (Queue size: " + currentSize + "/" + queueCapacity + ")");

                UploadResponse response = UploadResponse.newBuilder()
                        .setSuccess(true)
                        .setMessage("Video '" + filename + "' queued for processing ("
                                + currentSize + "/" + queueCapacity + ")")
                        .build();

                responseObserver.onNext(response);
                responseObserver.onCompleted();
            }
        };
    }

    /**
     * Notifies the Producer process that the bounded queue is full and the video was dropped.
     */
    private void notifyProducerQueueFull(StreamObserver<UploadResponse> responseObserver, String filename) {
        String rejectionMessage = "QUEUE_FULL: Consumer bounded queue is full (max capacity: "
                + queueCapacity + "). Video '" + filename + "' was dropped.";

        UploadResponse response = UploadResponse.newBuilder()
                .setSuccess(false)
                .setMessage(rejectionMessage)
                .build();

        responseObserver.onNext(response);
        responseObserver.onCompleted();
    }

    @PreDestroy
    public void stopConsumerWorkers() {
        consumerWorkerPool.shutdownNow();
        try {
            consumerWorkerPool.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}