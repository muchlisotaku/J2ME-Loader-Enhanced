package ru.playsoftware.j2meloader.gameguardian;

import android.util.Log;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * GameGuardian-like memory search and patch engine.
 *
 * Works on the in-memory byte array of a loaded MIDlet/process.
 * Supports:
 *  - Search by value (int, float, long, double, string, byte)
 *  - Filter/refine results after value changes
 *  - Patch (write) values at found addresses
 *  - Freeze values at specific addresses
 *  - History / undo patch
 */
public class MemoryEngine {

    private static final String TAG = "MemoryEngine";

    public enum ValueType {
        BYTE, SHORT, INT, LONG, FLOAT, DOUBLE, STRING_UTF8, AUTO
    }

    public static class MemoryAddress {
        public int    address;
        public byte[] originalBytes;
        public String displayValue;
        public ValueType type;

        public MemoryAddress(int address, byte[] originalBytes, String displayValue, ValueType type) {
            this.address       = address;
            this.originalBytes = originalBytes;
            this.displayValue  = displayValue;
            this.type          = type;
        }

        @Override
        public String toString() {
            return String.format("0x%08X  [%s]  = %s", address, type.name(), displayValue);
        }
    }

    public static class PatchRecord {
        public int    address;
        public byte[] originalBytes;
        public byte[] patchedBytes;
        public String description;
        public long   timestamp;

        public PatchRecord(int address, byte[] original, byte[] patched, String desc) {
            this.address       = address;
            this.originalBytes = original;
            this.patchedBytes  = patched;
            this.description   = desc;
            this.timestamp     = System.currentTimeMillis();
        }
    }

    // ── State ────────────────────────────────────────────────────────────────

    private byte[] memory;        // Simulated process memory
    private int    memoryBase;    // Base address offset
    private final List<MemoryAddress> searchResults = new ArrayList<>();
    private final List<PatchRecord>   patchHistory  = new ArrayList<>();
    private final Map<Integer, byte[]> frozenAddresses = new HashMap<>();
    private FreezeThread freezeThread;

    // ── Init ─────────────────────────────────────────────────────────────────

    /**
     * Attach to a memory dump (byte array).
     * In a real device with root, this would map /proc/<pid>/mem.
     */
    public void attachMemory(byte[] memoryDump, int baseAddress) {
        this.memory     = memoryDump;
        this.memoryBase = baseAddress;
        searchResults.clear();
        patchHistory.clear();
        frozenAddresses.clear();
        Log.d(TAG, "Memory attached: " + memoryDump.length + " bytes @ 0x"
                + Integer.toHexString(baseAddress));
    }

    public boolean isAttached() {
        return memory != null;
    }

    // ── Search ───────────────────────────────────────────────────────────────

    /**
     * First search: find all addresses matching value.
     */
    public List<MemoryAddress> search(String value, ValueType type) {
        requireAttached();
        searchResults.clear();

        byte[] pattern = valueToBytes(value, type);
        if (pattern == null) return searchResults;

        for (int i = 0; i <= memory.length - pattern.length; i++) {
            if (bytesMatch(memory, i, pattern)) {
                byte[] found = new byte[pattern.length];
                System.arraycopy(memory, i, found, 0, pattern.length);
                int addr = memoryBase + i;
                searchResults.add(new MemoryAddress(addr, found, value, type));
            }
        }

        Log.d(TAG, "Search '" + value + "' → " + searchResults.size() + " results");
        return new ArrayList<>(searchResults);
    }

    /**
     * Refine: filter current results to those that now equal newValue.
     * Call after the game state has changed.
     */
    public List<MemoryAddress> refine(String newValue, ValueType type) {
        requireAttached();
        byte[] pattern = valueToBytes(newValue, type);
        if (pattern == null) return searchResults;

        List<MemoryAddress> refined = new ArrayList<>();
        for (MemoryAddress ma : searchResults) {
            int offset = ma.address - memoryBase;
            if (offset >= 0 && offset + pattern.length <= memory.length) {
                if (bytesMatch(memory, offset, pattern)) {
                    ma.displayValue = newValue;
                    refined.add(ma);
                }
            }
        }

        searchResults.clear();
        searchResults.addAll(refined);
        Log.d(TAG, "Refined → " + searchResults.size() + " results");
        return new ArrayList<>(searchResults);
    }

    /**
     * Filter: keep only results where value has CHANGED (any change).
     */
    public List<MemoryAddress> filterChanged() {
        requireAttached();
        List<MemoryAddress> changed = new ArrayList<>();
        for (MemoryAddress ma : searchResults) {
            int offset = ma.address - memoryBase;
            if (offset >= 0 && offset + ma.originalBytes.length <= memory.length) {
                if (!bytesMatch(memory, offset, ma.originalBytes)) {
                    changed.add(ma);
                }
            }
        }
        searchResults.clear();
        searchResults.addAll(changed);
        return new ArrayList<>(searchResults);
    }

    /**
     * Filter: keep only results where value is UNCHANGED.
     */
    public List<MemoryAddress> filterUnchanged() {
        requireAttached();
        List<MemoryAddress> unchanged = new ArrayList<>();
        for (MemoryAddress ma : searchResults) {
            int offset = ma.address - memoryBase;
            if (offset >= 0 && offset + ma.originalBytes.length <= memory.length) {
                if (bytesMatch(memory, offset, ma.originalBytes)) {
                    unchanged.add(ma);
                }
            }
        }
        searchResults.clear();
        searchResults.addAll(unchanged);
        return new ArrayList<>(searchResults);
    }

    // ── Patch ────────────────────────────────────────────────────────────────

    /**
     * Write a new value at the given address.
     */
    public boolean patch(int address, String newValue, ValueType type) {
        requireAttached();
        byte[] newBytes = valueToBytes(newValue, type);
        if (newBytes == null) return false;

        int offset = address - memoryBase;
        if (offset < 0 || offset + newBytes.length > memory.length) {
            Log.w(TAG, "Patch out of bounds @ 0x" + Integer.toHexString(address));
            return false;
        }

        byte[] original = new byte[newBytes.length];
        System.arraycopy(memory, offset, original, 0, newBytes.length);

        System.arraycopy(newBytes, 0, memory, offset, newBytes.length);

        PatchRecord record = new PatchRecord(address, original, newBytes,
                "Patch 0x" + Integer.toHexString(address) + " = " + newValue);
        patchHistory.add(record);

        Log.d(TAG, "Patched 0x" + Integer.toHexString(address) + " → " + newValue);
        return true;
    }

    /**
     * Undo the last patch.
     */
    public boolean undoLastPatch() {
        if (patchHistory.isEmpty()) return false;
        PatchRecord last = patchHistory.remove(patchHistory.size() - 1);
        int offset = last.address - memoryBase;
        if (offset >= 0 && offset + last.originalBytes.length <= memory.length) {
            System.arraycopy(last.originalBytes, 0, memory, offset, last.originalBytes.length);
            Log.d(TAG, "Undid patch @ 0x" + Integer.toHexString(last.address));
            return true;
        }
        return false;
    }

    /**
     * Read current raw bytes from an address.
     */
    public byte[] readBytes(int address, int length) {
        requireAttached();
        int offset = address - memoryBase;
        if (offset < 0 || offset + length > memory.length) return null;
        byte[] out = new byte[length];
        System.arraycopy(memory, offset, out, 0, length);
        return out;
    }

    /**
     * Read current int value at address.
     */
    public int readInt(int address) {
        byte[] b = readBytes(address, 4);
        if (b == null) return 0;
        return ((b[0] & 0xFF) << 24) | ((b[1] & 0xFF) << 16) |
               ((b[2] & 0xFF) << 8)  |  (b[3] & 0xFF);
    }

    // ── Freeze ───────────────────────────────────────────────────────────────

    /**
     * Freeze an address at its current value (keeps overwriting it in a background thread).
     */
    public void freeze(int address, String value, ValueType type) {
        byte[] bytes = valueToBytes(value, type);
        if (bytes == null) return;
        frozenAddresses.put(address, bytes);
        ensureFreezeThread();
        Log.d(TAG, "Frozen 0x" + Integer.toHexString(address) + " = " + value);
    }

    /**
     * Unfreeze an address.
     */
    public void unfreeze(int address) {
        frozenAddresses.remove(address);
        if (frozenAddresses.isEmpty() && freezeThread != null) {
            freezeThread.stopFreeze();
            freezeThread = null;
        }
        Log.d(TAG, "Unfrozen 0x" + Integer.toHexString(address));
    }

    public void unfreezeAll() {
        frozenAddresses.clear();
        if (freezeThread != null) {
            freezeThread.stopFreeze();
            freezeThread = null;
        }
    }

    private void ensureFreezeThread() {
        if (freezeThread == null || !freezeThread.running) {
            freezeThread = new FreezeThread();
            freezeThread.start();
        }
    }

    private class FreezeThread extends Thread {
        volatile boolean running = true;

        FreezeThread() { super("FreezeThread"); setDaemon(true); }

        @Override
        public void run() {
            while (running) {
                for (Map.Entry<Integer, byte[]> entry : frozenAddresses.entrySet()) {
                    int addr   = entry.getKey();
                    byte[] val = entry.getValue();
                    int offset = addr - memoryBase;
                    if (memory != null && offset >= 0 && offset + val.length <= memory.length) {
                        System.arraycopy(val, 0, memory, offset, val.length);
                    }
                }
                try { Thread.sleep(50); } catch (InterruptedException ignored) {}
            }
        }

        void stopFreeze() { running = false; }
    }

    // ── Value Conversion ──────────────────────────────────────────────────────

    /**
     * Convert a string value to its byte representation.
     */
    public static byte[] valueToBytes(String value, ValueType type) {
        try {
            switch (type) {
                case BYTE:
                    return new byte[]{ (byte) Integer.parseInt(value) };
                case SHORT: {
                    short s = Short.parseShort(value);
                    return new byte[]{ (byte)(s >> 8), (byte)s };
                }
                case INT: {
                    int v = Integer.parseInt(value);
                    return new byte[]{
                        (byte)(v >> 24), (byte)(v >> 16), (byte)(v >> 8), (byte)v
                    };
                }
                case LONG: {
                    long v = Long.parseLong(value);
                    byte[] b = new byte[8];
                    for (int i = 7; i >= 0; i--) { b[i] = (byte)(v & 0xFF); v >>= 8; }
                    return b;
                }
                case FLOAT: {
                    int bits = Float.floatToIntBits(Float.parseFloat(value));
                    return new byte[]{
                        (byte)(bits >> 24), (byte)(bits >> 16), (byte)(bits >> 8), (byte)bits
                    };
                }
                case DOUBLE: {
                    long bits = Double.doubleToLongBits(Double.parseDouble(value));
                    byte[] b = new byte[8];
                    for (int i = 7; i >= 0; i--) { b[i] = (byte)(bits & 0xFF); bits >>= 8; }
                    return b;
                }
                case STRING_UTF8:
                    return value.getBytes("UTF-8");
                case AUTO:
                    // Try int first, then float, then string
                    try { return valueToBytes(value, ValueType.INT); }
                    catch (NumberFormatException e1) {
                        try { return valueToBytes(value, ValueType.FLOAT); }
                        catch (NumberFormatException e2) {
                            return valueToBytes(value, ValueType.STRING_UTF8);
                        }
                    }
            }
        } catch (Exception e) {
            Log.w(TAG, "Cannot convert '" + value + "' to " + type);
        }
        return null;
    }

    /**
     * Convert bytes back to a readable string for the given type.
     */
    public static String bytesToValue(byte[] bytes, ValueType type) {
        if (bytes == null || bytes.length == 0) return "null";
        try {
            switch (type) {
                case BYTE:   return String.valueOf(bytes[0] & 0xFF);
                case SHORT:  return String.valueOf(((bytes[0] & 0xFF) << 8) | (bytes[1] & 0xFF));
                case INT: {
                    int v = ((bytes[0] & 0xFF) << 24) | ((bytes[1] & 0xFF) << 16) |
                            ((bytes[2] & 0xFF) << 8)  |  (bytes[3] & 0xFF);
                    return String.valueOf(v);
                }
                case FLOAT: {
                    int bits = ((bytes[0] & 0xFF) << 24) | ((bytes[1] & 0xFF) << 16) |
                               ((bytes[2] & 0xFF) << 8)  |  (bytes[3] & 0xFF);
                    return String.valueOf(Float.intBitsToFloat(bits));
                }
                case STRING_UTF8:
                    return new String(bytes, "UTF-8");
                default:
                    return bytesToHex(bytes);
            }
        } catch (Exception e) {
            return bytesToHex(bytes);
        }
    }

    public static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format("%02X ", b));
        return sb.toString().trim();
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private boolean bytesMatch(byte[] data, int offset, byte[] pattern) {
        for (int i = 0; i < pattern.length; i++) {
            if (data[offset + i] != pattern[i]) return false;
        }
        return true;
    }

    private void requireAttached() {
        if (memory == null) throw new IllegalStateException("No memory attached");
    }

    public List<MemoryAddress> getLastResults() { return new ArrayList<>(searchResults); }
    public List<PatchRecord>   getPatchHistory() { return new ArrayList<>(patchHistory); }
    public int getResultCount() { return searchResults.size(); }
    public int getMemorySize()  { return memory != null ? memory.length : 0; }
}
