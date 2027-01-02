/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.content.Context;

import androidx.annotation.Nullable;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import app.morphe.extension.music.crossfade.analysis.TrackAnalysis;
import app.morphe.extension.music.crossfade.analysis.TrackAnalyzer;
import app.morphe.extension.music.crossfade.analysis.TrackFeatures;
import app.morphe.extension.music.crossfade.plan.FeatureParts;
import app.morphe.extension.shared.Utils;

/**
 * features of each analyzed song so audio gets analyzed once
 * updates keep them, the analysis is made from them again each time
 * older MEASURES get used till the audio is there again, only a new STORED_VERSION drops all
 */
public final class FeatureStore {
    /** whole song, its start, or the rest past a skipped start that never got downloaded */
    private enum Kind {
        WHOLE(".xff", 0x58464631), START(".xfs", 0x58465331), REST(".xfr", 0x58465231);

        final String suffix;
        final int magic;

        Kind(String suffix, int magic) {
            this.suffix = suffix;
            this.magic = magic;
        }
    }

    private static final long MAX_BYTES = 300L * 1024 * 1024;
    private static final double REST_SLACK_SECONDS = 0.5;

    /** analysis of part of a song as if it was the whole song */
    static final class Part {
        final TrackAnalysis analysis;
        final double from;
        final double trackSeconds;

        Part(TrackAnalysis analysis, double from, double trackSeconds) {
            this.analysis = analysis;
            this.from = from;
            this.trackSeconds = trackSeconds;
        }
    }

    private record Stored(@Nullable TrackFeatures features, double from, double to, double trackSeconds, int measures) {
    }

    private static final Map<String, Part> parts = new LinkedHashMap<>(8, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Part> eldest) {
            return size() > 8;
        }
    };
    private static final Map<String, Stored> extents = new ConcurrentHashMap<>();
    private static volatile int changes;

    private FeatureStore() {
    }

    @Nullable
    static Part outgoing(String videoId, double from, double to) {
        return part(videoId, from, to, true);
    }

    @Nullable
    static Part incoming(String videoId, double from) {
        return hasIncoming(videoId, from) ? part(videoId, from, 0, false) : null;
    }

    @Nullable
    private static Part part(String videoId, double from, double to, boolean outgoing) {
        String key = videoId + " " + from + " " + to + " " + outgoing;
        synchronized (parts) {
            Part known = parts.get(key);
            if (known != null) return known;
            Stored r = read(videoId, Kind.WHOLE, true);
            if (r == null && (outgoing || from > 0)) r = read(videoId, Kind.REST, true);
            if (!outgoing && (r == null || r.from > from + REST_SLACK_SECONDS)) r = read(videoId, Kind.START, true);
            if (r == null) return null;
            TrackFeatures f = r.features;
            // what never came of its start isnt part of it either
            double begins = Math.max(from, r.from), seconds = (to > 0 ? to : r.trackSeconds) - begins;
            if (begins > 0 || to > 0) {
                int first = (int) Math.round((begins - r.from) * f.frameRate);
                f = FeatureParts.slice(f, first, (int) Math.round((begins + seconds - r.from) * f.frameRate));
                seconds += begins - (r.from + first / f.frameRate);
                begins = r.from + first / f.frameRate;
            }
            Part p = new Part(outgoing ? TrackAnalysis.compute(f, seconds) : TrackLibrary.incoming(f, seconds), begins, r.trackSeconds);
            parts.put(key, p);
            return p;
        }
    }

    static boolean hasIncoming(String videoId, double from) {
        if (from == 0 || has(videoId, true)) return has(videoId, false);
        Stored rest = read(videoId, Kind.REST, false);
        if (rest != null && rest.from <= from + REST_SLACK_SECONDS) return true;
        Stored start = read(videoId, Kind.START, false);
        // a bit less for the frames an analysis ends short
        return start != null && start.to >= Math.min(from + EngineDefaults.INCOMING_LOOKAHEAD_SECONDS, start.trackSeconds) - 1.0;
    }

    static double trackSeconds(String videoId) {
        for (Kind kind : Kind.values()) {
            Stored s = read(videoId, kind, false);
            if (s != null) return s.trackSeconds;
        }
        return 0;
    }

    static boolean hasRest(String videoId) {
        return !has(videoId, true) && isFile(videoId, Kind.REST);
    }

    public static boolean has(String videoId, boolean complete) {
        return isFile(videoId, Kind.WHOLE) || !complete && isFile(videoId, Kind.START);
    }

    static boolean isCurrent(String videoId) {
        Stored whole = read(videoId, Kind.WHOLE, false);
        return whole != null && whole.measures >= EngineDefaults.MEASURES;
    }

    public static void put(String videoId, TrackFeatures features, double trackSeconds) {
        write(videoId, Kind.WHOLE, features, 0, trackSeconds);
    }

    public static void putIncoming(String videoId, TrackFeatures start, double trackSeconds, double skipped) {
        double look = EngineDefaults.INCOMING_LOOKAHEAD_SECONDS + skipped;
        write(videoId, Kind.START, TrackAnalyzer.truncate(start, (int) Math.round(look * start.frameRate)), 0, trackSeconds);
    }

    static void putRest(String videoId, TrackFeatures features, double from, double trackSeconds) {
        write(videoId, Kind.REST, features, from, trackSeconds);
    }

    private static void write(String videoId, Kind kind, TrackFeatures features, double from, double trackSeconds) {
        File file = fileOf(videoId, kind);
        if (file == null || kind != Kind.WHOLE && has(videoId, true)) return;
        // written under another name then renamed so a file that exists is complete
        File part = new File(file.getPath() + "." + System.nanoTime() + ".part");
        try {
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(
                    new GZIPOutputStream(new FileOutputStream(part)), 1 << 16))) {
                out.writeInt(kind.magic);
                out.writeInt(EngineDefaults.MEASURES);
                out.writeDouble(trackSeconds);
                if (kind == Kind.REST) out.writeDouble(from);
                features.write(out);
            }
            if (!part.renameTo(file)) throw new IOException("rename failed");
        } catch (Exception | OutOfMemoryError ex) {
            CrossfadeLog.warn("cache write failed for " + videoId, ex);
            part.delete();
            return;
        }
        synchronized (parts) {
            parts.keySet().removeIf(key -> key.startsWith(videoId + " "));
        }
        extents.remove(file.getName());
        if (kind == Kind.WHOLE) {
            for (Kind other : new Kind[]{Kind.START, Kind.REST}) fileOf(videoId, other).delete();
        }
        trim();
        changes++;
    }

    @Nullable
    private static Stored read(String videoId, Kind kind, boolean whole) {
        File file = fileOf(videoId, kind);
        if (file == null || !file.isFile()) return null;
        Stored known = whole ? null : extents.get(file.getName());
        if (known != null) return known;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(
                new GZIPInputStream(new FileInputStream(file)), 1 << 16))) {
            if (in.readInt() != kind.magic) throw new IOException("not a song's features");
            int measures = in.readInt();
            double trackSeconds = in.readDouble(), from = kind == Kind.REST ? in.readDouble() : 0;
            if (whole) {
                TrackFeatures features = TrackFeatures.read(in);
                if (in.read() != -1) throw new IOException("more than its features");
                file.setLastModified(System.currentTimeMillis());
                return new Stored(features, from, from + features.durationSeconds(), trackSeconds, measures);
            }
            // head of TrackFeatures.write, format then frames per sec then frames
            in.readByte();
            double frameRate = in.readDouble();
            Stored extent = new Stored(null, from, from + in.readInt() / frameRate, trackSeconds, measures);
            extents.put(file.getName(), extent);
            return extent;
        } catch (Exception | OutOfMemoryError ex) {
            CrossfadeLog.warn("stored features read failed for " + videoId, ex);
            file.delete();
            return null;
        }
    }

    static void removeLeftovers() {
        File dir = directory();
        File[] all = dir == null ? null : dir.getParentFile().listFiles();
        if (all == null) return;
        for (File f : all) {
            if (f.equals(dir)) continue;
            int songs = files(f).length;
            deleteTree(f);
            CrossfadeLog.info("stored songs of version " + f.getName() + " deleted, " + songs + " files");
        }
        for (File f : files(dir)) if (kindOf(f) == null) deleteTree(f);
    }

    private static void deleteTree(File f) {
        for (File inside : files(f)) deleteTree(inside);
        f.delete();
    }

    public static long[] usage() {
        Set<String> songs = new HashSet<>();
        long bytes = 0;
        for (File f : files(directory())) {
            songs.add(f.getName().split("\\.")[0]);
            bytes += f.length();
        }
        return new long[]{songs.size(), bytes};
    }

    public static int changes() {
        return changes;
    }

    public static void clear() {
        synchronized (parts) {
            parts.clear();
        }
        extents.clear();
        for (File f : files(directory())) f.delete();
        changes++;
    }

    @Nullable
    private static File directory() {
        Context context = Utils.getContext();
        return context == null ? null : new File(new File(context.getFilesDir(), "crossfade-features"), EngineDefaults.STORED_VERSION);
    }

    private static File[] files(@Nullable File dir) {
        File[] files = dir == null ? null : dir.listFiles();
        return files == null ? new File[0] : files;
    }

    @Nullable
    private static Kind kindOf(File f) {
        for (Kind kind : Kind.values()) if (f.getName().endsWith(kind.suffix)) return kind;
        return null;
    }

    private static boolean isFile(String videoId, Kind kind) {
        File file = fileOf(videoId, kind);
        return file != null && file.isFile();
    }

    @Nullable
    private static File fileOf(String videoId, Kind kind) {
        File dir = directory();
        if (dir == null || videoId == null || !videoId.matches("[A-Za-z0-9_-]{1,64}")) return null;
        if (!dir.isDirectory() && !dir.mkdirs()) return null;
        return new File(dir, videoId + kind.suffix);
    }

    private static void trim() {
        File[] files = files(directory());
        long total = 0;
        for (File f : files) total += f.length();
        if (total <= MAX_BYTES) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (File f : files) {
            if (total <= MAX_BYTES * 0.8) break;
            total -= f.length();
            f.delete();
        }
    }
}
