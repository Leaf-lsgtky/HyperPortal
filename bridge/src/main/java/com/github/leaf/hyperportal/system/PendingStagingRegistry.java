// SPDX-License-Identifier: GPL-3.0-or-later
package com.github.leaf.hyperportal.system;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Coordinates out-of-order asynchronous media staging between an application's background writer
 * ({@code Bridge}) and SystemUI consumers ({@code ContentProvider} reads, gallery save, share,
 * QR scan, and Transfer Dock).
 *
 * <p>All methods are pure Java with no Android framework dependencies so every race condition
 * can be exercised directly in JVM unit tests.
 */
public final class PendingStagingRegistry {

    public enum State {
        PENDING,
        READY,
        FAILED
    }

    public static final String STAGING_PART_SUFFIX = ".hp_part";
    private static final long DEFAULT_MAX_COMPLETED_AGE_NANOS = 60_000_000_000L;
    private static final int DEFAULT_MAX_ENTRIES = 64;

    private static final class Entry {
        final String name;
        int ownerUid;
        State state = State.PENDING;
        String resolvedMime;
        long createdAtNanos;
        long finishedAtNanos;

        Entry(String name, int ownerUid, long nowNanos) {
            this.name = name;
            this.ownerUid = ownerUid;
            this.createdAtNanos = nowNanos;
        }
    }

    private final long maxCompletedAgeNanos;
    private final int maxEntries;
    private final Map<String, Entry> entries = new HashMap<>();

    public PendingStagingRegistry() {
        this(DEFAULT_MAX_COMPLETED_AGE_NANOS, DEFAULT_MAX_ENTRIES);
    }

    public PendingStagingRegistry(long maxCompletedAgeMs, int maxEntries) {
        this.maxCompletedAgeNanos = Math.max(1_000_000L, maxCompletedAgeMs * 1_000_000L);
        this.maxEntries = Math.max(4, maxEntries);
    }

    /**
     * Registers a pending staged file announced via {@code ACTION_SHOW}. Preserves {@link State#READY}
     * or {@link State#FAILED} if the background writer already completed before {@code ACTION_SHOW} ran.
     */
    public synchronized boolean registerPending(String name, int expectedUid) {
        if (isInvalidName(name)) {
            return false;
        }
        long now = System.nanoTime();
        pruneLocked(now);
        Entry existing = entries.get(name);
        if (existing == null) {
            entries.put(name, new Entry(name, expectedUid, now));
            return true;
        }
        if (isUidMismatch(existing.ownerUid, expectedUid)) {
            return false;
        }
        if (existing.ownerUid < 0 && expectedUid >= 0) {
            existing.ownerUid = expectedUid;
        }
        // Keep READY or FAILED as-is (do not regress an already finished write back to PENDING).
        return true;
    }

    /**
     * Marks that the source app's background worker has opened the {@code .hp_part} file for writing.
     * Binds {@code callerUid} so other UIDs cannot hijack commit or abort calls.
     */
    public synchronized boolean markWritingStarted(String name, int callerUid) {
        if (isInvalidName(name)) {
            return false;
        }
        long now = System.nanoTime();
        pruneLocked(now);
        Entry existing = entries.get(name);
        if (existing == null) {
            entries.put(name, new Entry(name, callerUid, now));
            return true;
        }
        if (isUidMismatch(existing.ownerUid, callerUid)) {
            return false;
        }
        if (existing.ownerUid < 0 && callerUid >= 0) {
            existing.ownerUid = callerUid;
        }
        if (existing.state != State.PENDING) {
            // Re-opening a name explicitly resets it to PENDING for a fresh staged write.
            existing.state = State.PENDING;
            existing.resolvedMime = null;
            existing.createdAtNanos = now;
            existing.finishedAtNanos = 0L;
        }
        return true;
    }

    /**
     * Atomically promotes {@code partFile} to {@code targetFile} and unblocks waiters.
     * File I/O occurs outside the registry monitor so concurrent drags do not stall each other.
     */
    public boolean commitFile(
            String name, int callerUid, File partFile, File targetFile, String resolvedMime) {
        if (isInvalidName(name) || partFile == null || targetFile == null) {
            return false;
        }
        synchronized (this) {
            Entry existing = entries.get(name);
            if (existing == null) {
                existing = new Entry(name, callerUid, System.nanoTime());
                entries.put(name, existing);
            } else {
                if (isUidMismatch(existing.ownerUid, callerUid)) {
                    return false;
                }
                if (existing.ownerUid < 0 && callerUid >= 0) {
                    existing.ownerUid = callerUid;
                }
            }
        }

        boolean nonEmptyPart = partFile.isFile() && partFile.length() > 0L;
        boolean movedOk = nonEmptyPart && moveFileReplacing(partFile, targetFile);
        boolean validTarget = movedOk && targetFile.isFile() && targetFile.length() > 0L;
        if (!validTarget) {
            deleteQuietly(partFile);
            if (!movedOk) {
                // Leave any pre-existing target intact only when we did not just move an empty file there.
            } else {
                deleteQuietly(targetFile);
            }
        }

        synchronized (this) {
            Entry current = entries.get(name);
            if (current == null) {
                current = new Entry(name, callerUid, System.nanoTime());
                entries.put(name, current);
            } else if (isUidMismatch(current.ownerUid, callerUid)) {
                return false;
            }
            if (validTarget) {
                current.state = State.READY;
                current.resolvedMime =
                        (resolvedMime != null && !resolvedMime.isEmpty()) ? resolvedMime : current.resolvedMime;
            } else {
                current.state = State.FAILED;
            }
            current.finishedAtNanos = System.nanoTime();
            pruneLocked(current.finishedAtNanos);
            this.notifyAll();
            return validTarget;
        }
    }

    /**
     * Marks a pending staged file as failed and deletes any partial temporary file so consumers
     * fall back immediately without waiting for timeout.
     */
    public boolean fail(String name, int callerUid, File partFile) {
        if (isInvalidName(name)) {
            return false;
        }
        synchronized (this) {
            Entry existing = entries.get(name);
            if (existing == null) {
                existing = new Entry(name, callerUid, System.nanoTime());
                entries.put(name, existing);
            } else if (isUidMismatch(existing.ownerUid, callerUid)) {
                return false;
            }
            existing.state = State.FAILED;
            existing.finishedAtNanos = System.nanoTime();
            pruneLocked(existing.finishedAtNanos);
            this.notifyAll();
        }
        deleteQuietly(partFile);
        return true;
    }

    /**
     * Waits up to {@code timeoutMs} for a pending entry to transition out of {@link State#PENDING}.
     * Unregistered entries return {@code true} immediately (meaning the file is not awaiting staging).
     */
    public synchronized boolean awaitReady(String name, long timeoutMs) {
        if (isInvalidName(name)) {
            return true;
        }
        Entry entry = entries.get(name);
        if (entry == null) {
            return true;
        }
        if (entry.state == State.READY) {
            return true;
        }
        if (entry.state == State.FAILED) {
            return false;
        }
        long waitNanos = Math.max(0L, timeoutMs) * 1_000_000L;
        long deadlineNanos = System.nanoTime() + waitNanos;
        while (entry.state == State.PENDING) {
            long remainingNanos = deadlineNanos - System.nanoTime();
            if (remainingNanos <= 0L) {
                entry.state = State.FAILED;
                entry.finishedAtNanos = System.nanoTime();
                this.notifyAll();
                return false;
            }
            long millis = remainingNanos / 1_000_000L;
            int subNanos = (int) (remainingNanos % 1_000_000L);
            try {
                this.wait(millis, subNanos);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return entry.state == State.READY;
    }

    public synchronized State getState(String name) {
        Entry entry = name == null ? null : entries.get(name);
        return entry == null ? null : entry.state;
    }

    public synchronized String getResolvedMime(String name) {
        Entry entry = name == null ? null : entries.get(name);
        return entry == null ? null : entry.resolvedMime;
    }

    /**
     * Returns {@code true} when {@code file} is an active {@code .hp_part} file that cache pruning
     * must leave untouched.
     */
    public synchronized boolean isProtectedPartFile(File file, long maxPartAgeMs, long nowWallMs) {
        if (file == null) {
            return false;
        }
        String fileName = file.getName();
        if (!fileName.endsWith(STAGING_PART_SUFFIX)) {
            return false;
        }
        String baseName = fileName.substring(0, fileName.length() - STAGING_PART_SUFFIX.length());
        Entry entry = entries.get(baseName);
        if (entry != null && entry.state == State.PENDING) {
            return true;
        }
        long lastModified = file.lastModified();
        return lastModified > 0L && (nowWallMs - lastModified) < Math.max(1000L, maxPartAgeMs);
    }

    private void pruneLocked(long nowNanos) {
        Iterator<Map.Entry<String, Entry>> it = entries.entrySet().iterator();
        while (it.hasNext()) {
            Entry e = it.next().getValue();
            if (e.state != State.PENDING && e.finishedAtNanos > 0L
                    && (nowNanos - e.finishedAtNanos) > maxCompletedAgeNanos) {
                it.remove();
            } else if (e.state == State.PENDING
                    && (nowNanos - e.createdAtNanos) > Math.max(maxCompletedAgeNanos, 60_000_000_000L)) {
                it.remove();
            }
        }
        if (entries.size() <= maxEntries) {
            return;
        }
        // Evict oldest finished entries if capacity exceeded.
        while (entries.size() > maxEntries) {
            String oldestFinishedKey = null;
            long oldestNanos = Long.MAX_VALUE;
            for (Map.Entry<String, Entry> pair : entries.entrySet()) {
                Entry e = pair.getValue();
                if (e.state != State.PENDING && e.finishedAtNanos < oldestNanos) {
                    oldestNanos = e.finishedAtNanos;
                    oldestFinishedKey = pair.getKey();
                }
            }
            if (oldestFinishedKey == null) {
                break;
            }
            entries.remove(oldestFinishedKey);
        }
    }

    private static boolean moveFileReplacing(File src, File dst) {
        if (!src.isFile()) {
            return false;
        }
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try {
            Files.move(
                    src.toPath(),
                    dst.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (AtomicMoveNotSupportedException ignored) {
            try {
                Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
                return true;
            } catch (IOException ignored2) {
                // Fall through to java.io.File.renameTo
            }
        } catch (IOException ignored) {
            // Fall through to java.io.File.renameTo
        }
        if (dst.exists() && !dst.delete()) {
            return false;
        }
        return src.renameTo(dst);
    }

    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private static boolean isUidMismatch(int expectedUid, int actualUid) {
        return expectedUid >= 0 && actualUid >= 0 && expectedUid != actualUid;
    }

    private static boolean isInvalidName(String name) {
        return name == null || name.isEmpty();
    }
}
