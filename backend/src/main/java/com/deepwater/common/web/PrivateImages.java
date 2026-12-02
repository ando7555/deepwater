package com.deepwater.common.web;

import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** Responses for a person's own photos, shared by every module that serves them (profile, Amber). */
public final class PrivateImages {
    private PrivateImages() {}

    /** A photo as image/jpeg that only the signed-in viewer's browser may keep for a few minutes. */
    public static ResponseEntity<byte[]> jpeg(byte[] bytes) {
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_JPEG)
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .body(bytes);
    }
}
