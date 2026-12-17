package com.atai44.ankigate;

import android.os.Environment;
import java.io.File;
import java.util.Locale;

/**
 * AnkiDroid's media folder (pictures and audio used by cards). AnkiDroid has no way to hand
 * these files to other apps, so they can only be read straight from storage: that works when
 * AnkiDroid keeps its collection in the shared "AnkiDroid" folder and Anki Jail has all-files
 * access. A Play Store AnkiDroid keeps it in its private folder, which no other app can read.
 */
final class Media {
    /** Cards are loaded from this made-up address so their relative media links can be recognised and served from disk. */
    static final String HOST = "media.ankijail.invalid";
    static final String BASE_URL = "https://" + HOST + "/";

    private Media() { }

    static File dir() {
        return new File(new File(Environment.getExternalStorageDirectory(), "AnkiDroid"), "collection.media");
    }

    static boolean hasAccess() {
        return Environment.isExternalStorageManager();
    }

    /** True if the media folder can actually be read. */
    static boolean available() {
        File d = dir();
        return hasAccess() && d.isDirectory() && d.canRead();
    }

    /** The media file with this name, or null if it's missing or the name tries to leave the folder. */
    static File file(String name) {
        if (name == null || name.isEmpty() || name.contains("/") || name.contains("\\") || name.startsWith(".")) return null;
        File f = new File(dir(), name);
        return f.isFile() && f.canRead() ? f : null;
    }

    static String mime(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        int dot = n.lastIndexOf('.');
        switch (dot < 0 ? "" : n.substring(dot + 1)) {
            case "jpg": case "jpeg": return "image/jpeg";
            case "png": return "image/png";
            case "gif": return "image/gif";
            case "webp": return "image/webp";
            case "svg": return "image/svg+xml";
            case "avif": return "image/avif";
            case "bmp": return "image/bmp";
            case "ico": return "image/x-icon";
            case "mp3": return "audio/mpeg";
            case "ogg": case "oga": case "opus": return "audio/ogg";
            case "wav": return "audio/wav";
            case "m4a": case "aac": return "audio/mp4";
            case "flac": return "audio/flac";
            case "mp4": return "video/mp4";
            case "webm": return "video/webm";
            case "css": return "text/css";
            case "js": return "text/javascript";
            case "ttf": return "font/ttf";
            case "otf": return "font/otf";
            case "woff": return "font/woff";
            case "woff2": return "font/woff2";
            default: return "application/octet-stream";
        }
    }
}
