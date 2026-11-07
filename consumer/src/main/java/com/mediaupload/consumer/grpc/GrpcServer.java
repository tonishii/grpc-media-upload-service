package com.mediaupload.consumer.grpc;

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

  @Value("${grpc.server.port}")
  private int port;

  public GrpcServer() {
  }

  @PostConstruct
  public void start() throws IOException {
    server = ServerBuilder
      .forPort(port)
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
