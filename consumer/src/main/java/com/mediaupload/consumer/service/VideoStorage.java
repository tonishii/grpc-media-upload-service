package com.mediaupload.consumer.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import jakarta.annotation.PostConstruct;

import java.nio.file.Files;
import java.nio.file.Path;
import java.io.IOException;

@Service
public class VideoStorage {
  @Value("${consumer.storage.directory}")
  private String storageDirectory;

  private Path videoPath;

  @PostConstruct
  public void initialize() throws IOException {

    videoPath = Path.of(storageDirectory)
        .toAbsolutePath()
        .normalize();

    Files.createDirectories(videoPath);

    System.out.println("Video storage: " + videoPath);
  }
}
