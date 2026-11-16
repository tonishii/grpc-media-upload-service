package com.mediaupload.consumer.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.springframework.http.HttpStatus.NOT_FOUND;

/** Read-only bridge between the consumer's completed uploads and its browser UI. */
@RestController
@RequestMapping("/api/media/videos")
public class MediaLibraryController {
    private static final Set<String> VIDEO_EXTENSIONS = Set.of("mp4", "webm", "ogg", "ogv", "mov", "m4v", "mkv", "avi");
    private final Path storageDirectory;

    public MediaLibraryController(@Value("${consumer.storage.directory:./data/videos}") String storageDirPath) {
        storageDirectory = Path.of(storageDirPath).toAbsolutePath().normalize();
    }

    public record VideoInfo(String filename, long size, Instant uploadedAt, String url) {}

    @GetMapping
    public ResponseEntity<List<VideoInfo>> listVideos() throws IOException {
        List<VideoInfo> videos = new ArrayList<>();
        if (Files.isDirectory(storageDirectory)) {
            try (var files = Files.list(storageDirectory)) {
                for (Path file : files.filter(this::isVideo).toList()) {
                    String filename = file.getFileName().toString();
                    videos.add(new VideoInfo(filename, Files.size(file), Files.getLastModifiedTime(file).toInstant(),
                            "/api/media/videos/" + UriUtils.encodePathSegment(filename, StandardCharsets.UTF_8)));
                }
            }
        }
        videos.sort(Comparator.comparing(VideoInfo::uploadedAt).reversed().thenComparing(VideoInfo::filename));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(videos);
    }

    @GetMapping("/{filename}")
    public ResponseEntity<Resource> video(@PathVariable("filename") String filename) throws IOException {
        Path file = storageDirectory.resolve(filename).normalize();
        if (!storageDirectory.equals(file.getParent()) || !isVideo(file)) {
            throw new ResponseStatusException(NOT_FOUND, "Video not found");
        }
        MediaType contentType = MediaTypeFactory.getMediaType(filename).orElse(MediaType.APPLICATION_OCTET_STREAM);
        // Spring MVC handles HTTP Range requests for Resource responses, allowing seeking in the player.
        return ResponseEntity.ok().contentType(contentType)
                .cacheControl(CacheControl.noCache())
                .lastModified(Files.getLastModifiedTime(file).toMillis())
                .body(new FileSystemResource(file));
    }

    private boolean isVideo(Path file) {
        String filename = file.getFileName().toString();
        int dot = filename.lastIndexOf('.');
        return dot > 0 && VIDEO_EXTENSIONS.contains(filename.substring(dot + 1).toLowerCase(Locale.ROOT))
                && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS);
    }
}
