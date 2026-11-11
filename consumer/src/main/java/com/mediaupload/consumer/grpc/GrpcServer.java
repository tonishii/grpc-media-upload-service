package com.mediaupload.consumer.grpc;

import com.mediaupload.consumer.service.MediaUploadServiceImpl;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
public class GrpcServer {
  private Server server;
  private final int port;
  private final MediaUploadServiceImpl mediaUploadService;

  public GrpcServer(@Value("${grpc.server.port}") int port,
                    MediaUploadServiceImpl mediaUploadService) {
    this.port = port;
    this.mediaUploadService = mediaUploadService;
  }

  @PostConstruct
  public void start() throws IOException {
    server = ServerBuilder
            .forPort(port)
            .addService(mediaUploadService)
            .build()
            .start();

    System.out.println("gRPC server started on port " + port);
  }

  @PreDestroy
  public void stop() {
    if (server != null) {
      server.shutdown();
    }
  }
}
