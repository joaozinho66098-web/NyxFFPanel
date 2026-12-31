package com.nyx.ffpanel;

import android.media.projection.MediaProjection;

public final class ProjectionHolder {
    private static volatile MediaProjection projection;
    private static volatile String lastError = "";

    private ProjectionHolder() {}

    public static void set(MediaProjection p) {
        projection = p;
        lastError = "";
    }

    public static MediaProjection peek() {
        return projection;
    }

    public static MediaProjection take() {
        MediaProjection p = projection;
        projection = null;
        return p;
    }

    public static void error(String message) {
        lastError = message == null ? "" : message;
    }

    public static String lastError() {
        return lastError;
    }
}
