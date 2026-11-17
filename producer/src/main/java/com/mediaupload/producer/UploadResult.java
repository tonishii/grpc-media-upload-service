package com.mediaupload.producer;

/** Outcome of trying to upload one video. */
public enum UploadResult {
    /** Consumer accepted the video into its queue. */
    UPLOADED,
    /** Consumer's bounded queue was full, so the video was dropped (leaky bucket). Not retried. */
    DROPPED,
    /** Compression or upload failed (after any retries). */
    FAILED
}
