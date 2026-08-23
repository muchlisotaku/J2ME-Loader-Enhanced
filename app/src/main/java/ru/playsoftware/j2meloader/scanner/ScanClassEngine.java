package ru.playsoftware.j2meloader.scanner;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Scan Class Engine
 * - Lists and validates PNG resources inside a JAR
 * - Extracts all readable strings from class constant pools
 * - Detects obfuscated / broken resources
 */
public class ScanClassEngine {

    private static final String TAG = "ScanClassEngine";

    // PNG magic bytes: \x89PNG\r\n\x1a\n
    private static final byte[] PNG_MAGIC = {
        (byte)0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
    };

    public enum EntryType { PNG, CLASS, TEXT, BINARY, JAD }

    public static class ClassScanResult {
        public String  entryName;
        public EntryType type;
        // For PNG
        public boolean isPngValid;
        public int     pngWidth;
        public int     pngHeight;
        public long    fileSize;
        public String  error;
        // For CLASS
        public List<String> strings = new ArrayList<>();
        public int     classVersion;
        // General
        public String  notes;

        @Override
        public String toString() {
            switch (type) {
                case PNG:
                    return entryName + " [PNG " + pngWidth + "x" + pngHeight + "]"
                            + (isPngValid ? " ✓" : " ✗ " + error);
                case CLASS:
                    return entryName + " [CLASS v" + classVersion + "] strings=" + strings.size();
                default:
                    return entryName + " [" + type + "] " + fileSize + " bytes";
            }
        }
    }

    public interface ScanClassProgress {
        void onProgress(int current, int total, String entry);
        void onResult(ClassScanResult result);
        void onComplete(List<ClassScanResult> results);
        void onError(String error);
    }

    private volatile boolean cancelled = false;
    public void cancel() { cancelled = true; }

    /**
     * Scan all entries in a JAR:
     * - PNG entries: validate header, decode dimensions
     * - CLASS entries: extract constant pool strings, detect class version
     * - Other entries: just record type and size
     */
    public void scanJar(String jarPath, boolean extractClassStrings,
                        ScanClassProgress progress) {
        cancelled = false;
        new Thread(() -> {
            List<ClassScanResult> allResults = new ArrayList<>();
            try (JarFile jar = new JarFile(jarPath)) {
                List<JarEntry> entries = new ArrayList<>();
                Enumeration<JarEntry> enumeration = jar.entries();
                while (enumeration.hasMoreElements()) {
                    JarEntry e = enumeration.nextElement();
                    if (!e.isDirectory()) entries.add(e);
                }

                int total = entries.size();
                for (int i = 0; i < total; i++) {
                    if (cancelled) break;
                    JarEntry entry = entries.get(i);
                    progress.onProgress(i + 1, total, entry.getName());

                    ClassScanResult result = scanEntry(jar, entry, extractClassStrings);
                    allResults.add(result);
                    progress.onResult(result);
                }

                progress.onComplete(allResults);
            } catch (Exception e) {
                Log.e(TAG, "Scan class error", e);
                progress.onError("Error: " + e.getMessage());
            }
        }, "ScanClassThread").start();
    }

    private ClassScanResult scanEntry(JarFile jar, JarEntry entry, boolean extractStrings) {
        ClassScanResult result = new ClassScanResult();
        result.entryName = entry.getName();
        result.fileSize  = entry.getSize();

        String name = entry.getName().toLowerCase();

        if (name.endsWith(".png")) {
            result.type = EntryType.PNG;
            scanPngEntry(jar, entry, result);
        } else if (name.endsWith(".class")) {
            result.type = EntryType.CLASS;
            scanClassFileEntry(jar, entry, result, extractStrings);
        } else if (name.endsWith(".jad") || name.endsWith(".mf") ||
                   name.endsWith(".txt") || name.endsWith(".properties")) {
            result.type = EntryType.TEXT;
        } else {
            result.type = EntryType.BINARY;
        }

        return result;
    }

    /**
     * Validate a PNG entry: check magic bytes, decode with BitmapFactory.
     */
    private void scanPngEntry(JarFile jar, JarEntry entry, ClassScanResult result) {
        try (InputStream is = jar.getInputStream(entry)) {
            byte[] data = readAll(is);

            // Check PNG magic
            result.isPngValid = hasPngMagic(data);
            if (!result.isPngValid) {
                result.error = "Invalid PNG header (not a PNG file)";
                return;
            }

            // Decode dimensions
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, opts);

            if (opts.outWidth > 0 && opts.outHeight > 0) {
                result.pngWidth  = opts.outWidth;
                result.pngHeight = opts.outHeight;
            } else {
                result.isPngValid = false;
                result.error = "Could not decode PNG dimensions";
            }

            // Extra: read width/height from IHDR chunk (bytes 16–23)
            if (data.length >= 24) {
                int w = readInt(data, 16);
                int h = readInt(data, 20);
                if (result.pngWidth == 0) {
                    result.pngWidth  = w;
                    result.pngHeight = h;
                }
                result.notes = "IHDR: " + w + "x" + h;
            }

        } catch (Exception e) {
            result.isPngValid = false;
            result.error = e.getMessage();
        }
    }

    /**
     * Scan a .class file: extract version and constant pool strings.
     */
    private void scanClassFileEntry(JarFile jar, JarEntry entry,
                                     ClassScanResult result, boolean extractStrings) {
        try (java.io.DataInputStream dis =
                     new java.io.DataInputStream(jar.getInputStream(entry))) {
            int magic = dis.readInt();
            if (magic != 0xCAFEBABE) {
                result.error = "Not a valid .class file";
                return;
            }
            int minor = dis.readUnsignedShort();
            int major = dis.readUnsignedShort();
            result.classVersion = major;
            result.notes = "Class file version " + major + "." + minor
                    + " (Java " + javaVersionFromMajor(major) + ")";

            if (extractStrings) {
                result.strings = ScanStringEngine.extractConstantPoolStrings(dis);
            }
        } catch (Exception e) {
            result.error = "Parse error: " + e.getMessage();
        }
    }

    // ───────── Utilities ──────────────────────────────────────────────────────

    private byte[] readAll(InputStream is) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) != -1) baos.write(buf, 0, n);
        return baos.toByteArray();
    }

    private boolean hasPngMagic(byte[] data) {
        if (data.length < PNG_MAGIC.length) return false;
        for (int i = 0; i < PNG_MAGIC.length; i++) {
            if (data[i] != PNG_MAGIC[i]) return false;
        }
        return true;
    }

    private int readInt(byte[] data, int offset) {
        return ((data[offset] & 0xFF) << 24) |
               ((data[offset+1] & 0xFF) << 16) |
               ((data[offset+2] & 0xFF) << 8)  |
               (data[offset+3] & 0xFF);
    }

    private String javaVersionFromMajor(int major) {
        if (major >= 45 && major <= 65) return String.valueOf(major - 44);
        return "?";
    }

    /**
     * Filter results to only PNG entries.
     */
    public static List<ClassScanResult> filterPng(List<ClassScanResult> results) {
        List<ClassScanResult> out = new ArrayList<>();
        for (ClassScanResult r : results) if (r.type == EntryType.PNG) out.add(r);
        return out;
    }

    /**
     * Filter results to only CLASS entries.
     */
    public static List<ClassScanResult> filterClasses(List<ClassScanResult> results) {
        List<ClassScanResult> out = new ArrayList<>();
        for (ClassScanResult r : results) if (r.type == EntryType.CLASS) out.add(r);
        return out;
    }
}
