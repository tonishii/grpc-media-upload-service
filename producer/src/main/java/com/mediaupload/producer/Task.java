package com.mediaupload.producer;

import com.google.protobuf.ByteString;
import com.mediaupload.grpc.MediaUploadServiceGrpc;
import com.mediaupload.grpc.UploadRequest;
import com.mediaupload.grpc.UploadResponse;
import io.grpc.ManagedChannel;
import io.grpc.stub.StreamObserver;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;

public class Task implements Runnable {
    private final ManagedChannel channel;
    private final String folderPath;
    private final int threadId;
    private final int CHUNK_SIZE = 1024 * 1024; // 1 MB chunks

    public Task(ManagedChannel channel, String folderPath, int threadId) {
        this.channel = channel;
        this.folderPath = folderPath;
        this.threadId = threadId;
    }

    @Override
    public void run() {
        File folder = new File(folderPath);
        if (!folder.exists() || !folder.isDirectory()) {
            System.out.println("Thread " + threadId + ": Folder not found -> " + folderPath);
            return;
        }

        File[] files = folder.listFiles((dir, name) -> name.endsWith(".mp4"));
        if (files == null || files.length == 0) {
            System.out.println("Thread " + threadId + ": No videos found in -> " + folderPath);
            return;
        }

        for (File file : files) {
            uploadFile(file);
        }
    }

    private void uploadFile(File file) {
        // Create async stub for client streaming
        MediaUploadServiceGrpc.MediaUploadServiceStub asyncStub = MediaUploadServiceGrpc.newStub(channel);
        CountDownLatch finishLatch = new CountDownLatch(1);

        StreamObserver<UploadResponse> responseObserver = new StreamObserver<UploadResponse>() {
            @Override
            public void onNext(UploadResponse response) {
                System.out.println("Thread " + threadId + " received: " + response.getMessage());
            }

            @Override
            public void onError(Throwable t) {
                System.err.println("Thread " + threadId + " upload failed: " + t.getMessage());
                finishLatch.countDown();
            }

            @Override
            public void onCompleted() {
                System.out.println("Thread " + threadId + " finished uploading " + file.getName());
                finishLatch.countDown();
            }
        };

        StreamObserver<UploadRequest> requestObserver = asyncStub.uploadVideo(responseObserver);

        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] buffer = new byte[CHUNK_SIZE];
            int bytesRead;

            while ((bytesRead = fis.read(buffer)) != -1) {
                UploadRequest request = UploadRequest.newBuilder()
                        .setFilename(file.getName())
                        .setChunk(ByteString.copyFrom(buffer, 0, bytesRead))
                        .build();
                requestObserver.onNext(request);
            }
        } catch (IOException e) {
            requestObserver.onError(e);
            return;
        }

        requestObserver.onCompleted();

        try {
            finishLatch.await(); // Wait for server to respond before moving to the next file
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}