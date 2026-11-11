package com.mediaupload.consumer.service;

import com.mediaupload.grpc.MediaUploadServiceGrpc;
import com.mediaupload.grpc.UploadRequest;
import com.mediaupload.grpc.UploadResponse;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

@Service
public class MediaUploadServiceImpl extends MediaUploadServiceGrpc.MediaUploadServiceImplBase {
    private final Path storageDirectory;

    public MediaUploadServiceImpl(@Value("${consumer.storage.directory:./data/videos}") String storageDirPath) throws IOException {
        this.storageDirectory = Paths.get(storageDirPath);

        if (!Files.exists(this.storageDirectory)) {
            Files.createDirectories(this.storageDirectory);
        }
    }

    @Override
    public StreamObserver<UploadRequest> uploadVideo(StreamObserver<UploadResponse> responseObserver) {
        return new StreamObserver<>() {
            private OutputStream outputStream;
            private Path filePath;
            private boolean isFailed = false;

            @Override
            public void onNext(UploadRequest request) {
                if (isFailed) return;

                try {
                    // initialize the file stream on the first chunk
                    if (outputStream == null) {
                        // prevent directory traversal attacks
                        String filename = Paths.get(request.getFilename()).getFileName().toString();
                        filePath = storageDirectory.resolve(filename);

                        outputStream = Files.newOutputStream(filePath,
                                StandardOpenOption.CREATE,
                                StandardOpenOption.TRUNCATE_EXISTING);
                    }

                    // write the incoming byte chunk directly to the file on disk
                    request.getChunk().writeTo(outputStream);

                } catch (IOException e) {
                    isFailed = true;
                    System.err.println("Failed to write chunk for " + request.getFilename() + ": " + e.getMessage());
                    responseObserver.onError(Status.INTERNAL.withDescription("Disk write error").withCause(e).asRuntimeException());
                }
            }

            @Override
            public void onError(Throwable t) {
                System.err.println("Upload failed or cancelled by client: " + t.getMessage());
                closeStream();

                // TODO: Delete the corrupted/partial file if the upload fails mid-way
                if (filePath != null) {
                    try {
                        Files.deleteIfExists(filePath);
                    } catch (IOException e) {
                        System.err.println("Failed to delete partial file: " + e.getMessage());
                    }
                }
            }

            @Override
            public void onCompleted() {
                if (isFailed) return;

                closeStream();

                UploadResponse response = UploadResponse.newBuilder()
                        .setSuccess(true)
                        .setMessage("File " + filePath.getFileName() + " saved successfully")
                        .build();

                responseObserver.onNext(response);
                responseObserver.onCompleted();

                System.out.println("Finished receiving and saving: " + filePath.getFileName());
            }

            private void closeStream() {
                if (outputStream != null) {
                    try {
                        outputStream.close();
                    } catch (IOException e) {
                        System.err.println("Error closing output stream: " + e.getMessage());
                    }
                }
            }
        };
    }
}