package ru.playsoftware.j2meloader.scanner;

import android.util.Log;

import java.io.DataInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Pattern;

/**
 * Scan String Engine
 * Searches for string occurrences inside JAR entries (class files, text files, etc.)
 * Supports plain text search and regex.
 */
public class ScanStringEngine {

    private static final String TAG = "ScanStringEngine";

    public static class ScanResult {
        public String entryName;      // JAR entry (e.g. com/example/Main.class)
        public String matchedString;  // The matched string value
        public int    offset;         // Byte offset inside the entry
        public int    lineNumber;     // Line number (for text files)
        public String context;        // Surrounding context

        public ScanResult(String entryName, String matchedString, int offset) {
            this.entryName     = entryName;
            this.matchedString = matchedString;
            this.offset        = offset;
        }

        @Override
        public String toString() {
            return "[" + entryName + "] offset=" + offset + " → \"" + matchedString + "\"";
        }
    }

    public interface ScanProgress {
        void onProgress(int current, int total, String currentEntry);
        void onResult(ScanResult result);
        void onComplete(List<ScanResult> results);
        void onError(String error);
    }

    private volatile boolean cancelled = false;

    public void cancel() { cancelled = true; }

    /**
     * Scan all entries in a JAR file for the given query string.
     *
     * @param jarPath      path to the .jar file
     * @param query        string to search for
     * @param useRegex     whether query is a regex pattern
     * @param caseSensitive case-sensitive match
     * @param progress     callback for progress updates
     */
    public void scanJar(String jarPath, String query, boolean useRegex,
                        boolean caseSensitive, ScanProgress progress) {
        cancelled = false;
        new Thread(() -> {
            List<ScanResult> allResults = new ArrayList<>();
            try (JarFile jar = new JarFile(jarPath)) {
                List<JarEntry> entries = new ArrayList<>();
                Enumeration<JarEntry> enumeration = jar.entries();
                while (enumeration.hasMoreElements()) {
                    entries.add(enumeration.nextElement());
                }

                Pattern pattern = buildPattern(query, useRegex, caseSensitive);
                int total = entries.size();

                for (int i = 0; i < total; i++) {
                    if (cancelled) break;
                    JarEntry entry = entries.get(i);
                    if (entry.isDirectory()) continue;

                    progress.onProgress(i + 1, total, entry.getName());

                    List<ScanResult> results;
                    if (entry.getName().endsWith(".class")) {
                        results = scanClassEntry(jar, entry, pattern, query, caseSensitive);
                    } else {
                        results = scanTextEntry(jar, entry, pattern, query, caseSensitive);
                    }

                    for (ScanResult r : results) {
                        allResults.add(r);
                        progress.onResult(r);
                    }
                }

                progress.onComplete(allResults);
            } catch (Exception e) {
                Log.e(TAG, "Scan failed", e);
                progress.onError("Scan error: " + e.getMessage());
            }
        }, "ScanStringThread").start();
    }

    /**
     * Scan a .class bytecode entry — extracts UTF-8 constant pool strings.
     */
    private List<ScanResult> scanClassEntry(JarFile jar, JarEntry entry,
                                             Pattern pattern, String query,
                                             boolean caseSensitive) {
        List<ScanResult> results = new ArrayList<>();
        try (DataInputStream dis = new DataInputStream(jar.getInputStream(entry))) {
            List<String> constants = extractConstantPoolStrings(dis);
            for (String constant : constants) {
                if (matches(constant, pattern, query, caseSensitive)) {
                    ScanResult r = new ScanResult(entry.getName(), constant, -1);
                    r.context = "constant pool";
                    results.add(r);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Could not scan class: " + entry.getName(), e);
        }
        return results;
    }

    /**
     * Scan a plain-text or binary entry line by line.
     */
    private List<ScanResult> scanTextEntry(JarFile jar, JarEntry entry,
                                            Pattern pattern, String query,
                                            boolean caseSensitive) {
        List<ScanResult> results = new ArrayList<>();
        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(jar.getInputStream(entry), "UTF-8"))) {
            String line;
            int lineNum = 0;
            int offset = 0;
            while ((line = reader.readLine()) != null) {
                lineNum++;
                if (matches(line, pattern, query, caseSensitive)) {
                    ScanResult r = new ScanResult(entry.getName(), line.trim(), offset);
                    r.lineNumber = lineNum;
                    r.context = line.length() > 100 ? line.substring(0, 100) + "…" : line;
                    results.add(r);
                }
                offset += line.length() + 1;
            }
        } catch (Exception e) {
            // Binary files may fail UTF-8 decode — that's OK
        }
        return results;
    }

    /**
     * Parse Java .class bytecode to extract UTF-8 constant pool strings.
     * Constant pool format: https://docs.oracle.com/javase/specs/jvms/se8/html/jvms-4.html
     */
    public static List<String> extractConstantPoolStrings(DataInputStream dis) {
        List<String> strings = new ArrayList<>();
        try {
            int magic = dis.readInt();
            if (magic != 0xCAFEBABE) return strings; // Not a valid class file

            dis.readUnsignedShort(); // minor_version
            dis.readUnsignedShort(); // major_version

            int cpCount = dis.readUnsignedShort(); // constant_pool_count

            for (int i = 1; i < cpCount; i++) {
                int tag = dis.readUnsignedByte();
                switch (tag) {
                    case 1: // CONSTANT_Utf8
                        int length = dis.readUnsignedShort();
                        byte[] bytes = new byte[length];
                        dis.readFully(bytes);
                        strings.add(new String(bytes, "UTF-8"));
                        break;
                    case 3: case 4: dis.readInt();    break; // Integer, Float
                    case 5: case 6: dis.readLong(); i++; break; // Long, Double (take 2 slots)
                    case 7: case 8: case 16: case 19: case 20:
                        dis.readUnsignedShort(); break; // Class, String, MethodType, Module, Package
                    case 9: case 10: case 11: case 12:
                        dis.readInt(); break; // Fieldref, Methodref, InterfaceMethodref, NameAndType
                    case 15: dis.readUnsignedByte(); dis.readUnsignedShort(); break; // MethodHandle
                    case 17: case 18: dis.readInt(); break; // Dynamic, InvokeDynamic
                    default:
                        // Unknown tag - stop parsing
                        return strings;
                }
            }
        } catch (Exception e) {
            // Partial parse is acceptable
        }
        return strings;
    }

    private Pattern buildPattern(String query, boolean useRegex, boolean caseSensitive) {
        if (!useRegex) {
            query = Pattern.quote(query);
        }
        int flags = caseSensitive ? 0 : Pattern.CASE_INSENSITIVE;
        return Pattern.compile(query, flags);
    }

    private boolean matches(String text, Pattern pattern, String query, boolean caseSensitive) {
        if (text == null) return false;
        return pattern.matcher(text).find();
    }
}
