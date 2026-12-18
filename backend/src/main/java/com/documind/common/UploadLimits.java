package com.documind.common;

/** File limit shared by upload validation and multipart exception responses. */
public final class UploadLimits {
    public static final long MAX_FILE_BYTES = 30L * 1024 * 1024;
    public static final String TOO_LARGE_MESSAGE = "Files are limited to 30 MiB.";

    private UploadLimits() {}
}
