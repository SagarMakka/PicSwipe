package in.picswipe.studio;

import static android.media.MediaCodec.*;
import static android.media.MediaFormat.*;
import static android.provider.MediaStore.MediaColumns.*;

import android.content.*;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;

import java.io.*;
import java.nio.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.CancellationException;

final class VideoJob {
    interface Progress {
        void report(int percent);
    }

    final Context ctx;
    final Uri src;
    final Progress progress;
    final boolean exact;
    final long bytes;

    static final class Skip extends IOException {
        Skip(String text) {
            super(text);
        }
    }

    MediaFormat video, audio;
    int vi = -1, ai = -1, w, h, fps, rotation;
    long duration;
    MediaMuxer mux;
    int vt = -1, at = -1;
    long frames;
    long size;
    String codec = "";
    final MessageDigest inputHash;

    VideoJob(Context c, Uri uri, long length, boolean lossless, Progress notify) throws Exception {
        ctx = c;
        src = uri;
        bytes = length;
        exact = lossless;
        progress = notify;
        inputHash = MessageDigest.getInstance("SHA-256");
    }

    static void check() {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
    }

    void inspect(MediaExtractor in) throws Exception {
        for (int i = 0; i < in.getTrackCount(); i++) {
            MediaFormat f = in.getTrackFormat(i);
            String mime = f.getString(KEY_MIME);
            if (mime.startsWith("video/") && vi < 0) {
                vi = i;
                video = f;
            } else if (mime.startsWith("audio/") && ai < 0) {
                ai = i;
                audio = f;
            } else throw new Skip("tracks");
        }
        if (vi < 0) throw new Skip("format");
        w = video.getInteger(KEY_WIDTH);
        h = video.getInteger(KEY_HEIGHT);
        rotation = video.getInteger(KEY_ROTATION, 0);
        duration = video.getLong(KEY_DURATION, 0);
        if (duration <= 0 || w <= 0 || h <= 0) throw new Skip("format");
        fps = video.getInteger(KEY_FRAME_RATE, 30);
        if (!exact) {
            int color = video.getInteger(KEY_COLOR_TRANSFER, 0),
                    profile = video.getInteger(KEY_PROFILE, 0);
            String mime = video.getString(KEY_MIME);
            if (color == COLOR_TRANSFER_ST2084
                    || color == COLOR_TRANSFER_HLG
                    || video.containsKey(KEY_HDR_STATIC_INFO)
                    || mime.contains("dolby")
                    || mime.equals("video/hevc") && profile != 0 && profile != 1
                    || mime.equals("video/av01")
                    || mime.equals("video/x-vnd.on2.vp9") && profile > 1) throw new Skip("hdr");
            if (fps > 120 || fps <= 0 || w % 2 != 0 || h % 2 != 0) throw new Skip("format");
        }
    }

    Uri run() throws Exception {
        ContentResolver cr = ctx.getContentResolver();
        MediaExtractor input = new MediaExtractor();
        Uri output = null;
        boolean published = false;
        try {
            input.setDataSource(ctx, src, null);
            inspect(input);
            check();
            if (new StatFs(Environment.getExternalStorageDirectory().getPath()).getAvailableBytes()
                    < bytes + 48L * 1024 * 1024) throw new Skip("space");
            ContentValues cv = new ContentValues();
            cv.put(
                    DISPLAY_NAME,
                    "PicSwipe_" + (exact ? "Copy_" : "HQ_") + System.currentTimeMillis() + ".mp4");
            cv.put(RELATIVE_PATH, "Movies/PicSwipe");
            cv.put(MIME_TYPE, "video/mp4");
            cv.put(IS_PENDING, 1);
            output =
                    cr.insert(
                            MediaStore.Video.Media.getContentUri(
                                    MediaStore.VOLUME_EXTERNAL_PRIMARY),
                            cv);
            if (output == null) throw new IOException("output");
            try (ParcelFileDescriptor fd = cr.openFileDescriptor(output, "rw")) {
                mux =
                        new MediaMuxer(
                                fd.getFileDescriptor(),
                                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                try {
                    mux.setOrientationHint(rotation);
                    if (ai >= 0) at = mux.addTrack(audio);
                    if (exact) {
                        codec = "Original";
                        vt = mux.addTrack(video);
                        mux.start();
                        frames = copy(input, vi, vt, true, inputHash);
                    } else encode(input);
                    if (frames == 0) throw new IOException("no frames");
                    if (ai >= 0) {
                        MediaExtractor aud = new MediaExtractor();
                        try {
                            aud.setDataSource(ctx, src, null);
                            copy(aud, ai, at, false, inputHash);
                        } finally {
                            aud.release();
                        }
                    }
                    mux.stop();
                } finally {
                    mux.release();
                }
                size = fd.getStatSize();
            }
            check();
            if (size <= 0) throw new IOException("invalid");
            if (size >= bytes) throw new Skip("larger");
            progress.report(97);
            verify(output);
            check();
            cv.clear();
            cv.put(IS_PENDING, 0);
            if (cr.update(output, cv, null, null) != 1) throw new IOException("publish");
            published = true;
            return output;
        } finally {
            input.release();
            // Only a pending URI created by this job may be removed. Never remove the source.
            if (!published && output != null)
                try {
                    cr.delete(output, null, null);
                } catch (Exception ignored) {
                }
        }
    }

    long copy(MediaExtractor input, int track, int destination, boolean movie, MessageDigest hash)
            throws Exception {
        input.selectTrack(track);
        long count = 0;
        ByteBuffer buf = ByteBuffer.allocateDirect(512 * 1024);
        BufferInfo info = new BufferInfo();
        while (input.getSampleTrackIndex() >= 0) {
            check();
            long n = input.getSampleSize();
            if (n < 0) break;
            if (n > 40 * 1024 * 1024
                    || (input.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_ENCRYPTED) != 0)
                throw new Skip("format");
            if (n > buf.capacity()) buf = ByteBuffer.allocateDirect((int) n);
            buf.clear();
            int length = input.readSampleData(buf, 0);
            if (length < 0) break;
            buf.position(0);
            buf.limit(length);
            hash.update(buf.duplicate());
            if (destination >= 0) {
                info.set(
                        0,
                        length,
                        input.getSampleTime(),
                        input.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC);
                mux.writeSampleData(destination, buf, info);
                if (count % 20 == 0)
                    progress.report(
                            movie
                                    ? (int) Math.min(89, 89 * info.presentationTimeUs / duration)
                                    : 90
                                            + (int)
                                                    Math.min(
                                                            6,
                                                            6
                                                                    * info.presentationTimeUs
                                                                    / duration));
            }
            count++;
            input.advance();
        }
        input.unselectTrack(track);
        return count;
    }

    MediaCodec encoder() throws Exception {
        long bitrate =
                (long) (bytes * 8.0 * 1e6 / duration)
                        - (audio == null ? 0 : audio.getInteger(KEY_BIT_RATE, 128000));
        String sourceMime = video.getString(KEY_MIME);
        for (String type : new String[] {"video/hevc", "video/avc"}) {
            boolean hevc = type.equals("video/hevc");
            double factor = hevc && !sourceMime.equals(type) ? .64 : .80;
            long limit = (long) (w * (double) h * fps * (hevc ? .052 : .082));
            if (bitrate < 300000 || bitrate <= limit * 1.04) continue;
            int target = (int) Math.min(160000000, Math.max(limit, bitrate * factor));
            MediaFormat fmt = createVideoFormat(type, w, h);
            fmt.setInteger(KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            fmt.setInteger(KEY_FRAME_RATE, fps);
            fmt.setInteger(KEY_BIT_RATE, target);
            fmt.setInteger(KEY_I_FRAME_INTERVAL, 2);
            for (String key :
                    new String[] {KEY_COLOR_STANDARD, KEY_COLOR_RANGE, KEY_COLOR_TRANSFER})
                if (video.containsKey(key)) fmt.setInteger(key, video.getInteger(key));
            MediaCodec enc = null;
            try {
                String id =
                        new MediaCodecList(MediaCodecList.REGULAR_CODECS).findEncoderForFormat(fmt);
                if (id == null) continue;
                enc = MediaCodec.createByCodecName(id);
                enc.configure(fmt, null, null, CONFIGURE_FLAG_ENCODE);
                codec = hevc ? "HEVC" : "AVC";
                return enc;
            } catch (Exception ex) {
                if (enc != null) enc.release();
            }
        }
        throw new Skip("efficient");
    }

    void encode(MediaExtractor input) throws Exception {
        MediaCodec enc = encoder(), dec = null;
        try (Frames bridge = new Frames()) {
            bridge.open(enc.createInputSurface(), w, h);
            enc.start();
            dec = MediaCodec.createDecoderByType(video.getString(KEY_MIME));
            MediaFormat cfg = input.getTrackFormat(vi);
            cfg.setInteger(KEY_ROTATION, 0);
            dec.configure(cfg, bridge.surface, null, 0);
            dec.start();
            input.selectTrack(vi);
            boolean drained = false, finished = false;
            BufferInfo info = new BufferInfo();
            long last = SystemClock.elapsedRealtime(), firstTime = -1, outputCount = 0;
            while (true) {
                check();
                if (SystemClock.elapsedRealtime() - last > 60000)
                    throw new IOException("codec stall");
                int eo = enc.dequeueOutputBuffer(info, finished ? 10000 : 0);
                if (eo == INFO_OUTPUT_FORMAT_CHANGED) {
                    vt = mux.addTrack(enc.getOutputFormat());
                    mux.start();
                    continue;
                }
                if (eo >= 0) {
                    boolean eos = (info.flags & BUFFER_FLAG_END_OF_STREAM) != 0;
                    if (info.size > 0 && (info.flags & BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        ByteBuffer buf = enc.getOutputBuffer(eo);
                        buf.position(info.offset);
                        buf.limit(info.offset + info.size);
                        mux.writeSampleData(vt, buf, info);
                        outputCount++;
                        if (outputCount % 5 == 0)
                            progress.report(
                                    (int) Math.min(89, 89 * info.presentationTimeUs / duration));
                    }
                    enc.releaseOutputBuffer(eo, false);
                    last = SystemClock.elapsedRealtime();
                    if (eos) {
                        if (outputCount != frames) throw new IOException("frame mismatch");
                        break;
                    }
                    continue;
                }
                if (finished) continue;
                if (!drained) {
                    int slot = dec.dequeueInputBuffer(1000);
                    if (slot >= 0) {
                        ByteBuffer buf = dec.getInputBuffer(slot);
                        buf.clear();
                        int len = input.readSampleData(buf, 0);
                        if (len < 0) {
                            drained = true;
                            dec.queueInputBuffer(slot, 0, 0, 0, BUFFER_FLAG_END_OF_STREAM);
                        } else {
                            long pts = input.getSampleTime();
                            if (firstTime < 0) firstTime = pts;
                            dec.queueInputBuffer(slot, 0, len, pts, 0);
                            input.advance();
                        }
                    }
                }
                int out = dec.dequeueOutputBuffer(info, 5000);
                if (out >= 0) {
                    boolean render = info.size > 0;
                    long pts = info.presentationTimeUs;
                    boolean end = (info.flags & BUFFER_FLAG_END_OF_STREAM) != 0;
                    dec.releaseOutputBuffer(out, render);
                    if (render) {
                        bridge.render(pts);
                        frames++;
                        last = SystemClock.elapsedRealtime();
                    }
                    if (end) {
                        finished = true;
                        enc.signalEndOfInputStream();
                    }
                }
            }
        } finally {
            if (dec != null) dec.release();
            enc.release();
        }
    }

    void verify(Uri output) throws Exception {
        MediaExtractor out = new MediaExtractor();
        try {
            out.setDataSource(ctx, output, null);
            int v = -1, a = -1;
            for (int i = 0; i < out.getTrackCount(); i++) {
                MediaFormat f = out.getTrackFormat(i);
                if (f.getString(KEY_MIME).startsWith("video/")) v = i;
                else if (f.getString(KEY_MIME).startsWith("audio/")) a = i;
            }
            if (v < 0 || (ai >= 0) != (a >= 0)) throw new IOException("tracks");
            MediaFormat f = out.getTrackFormat(v);
            if (f.getInteger(KEY_WIDTH) != w
                    || f.getInteger(KEY_HEIGHT) != h
                    || f.getInteger(KEY_ROTATION, 0) != rotation
                    || Math.abs(f.getLong(KEY_DURATION, 0) - duration)
                            > Math.max(160000, 2000000 / Math.max(1, fps)))
                throw new IOException("duration");
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            if (exact && copy(out, v, -1, true, digest) != frames)
                throw new IOException("sample count");
            if (a >= 0) {
                MediaExtractor extra = new MediaExtractor();
                try {
                    extra.setDataSource(ctx, output, null);
                    copy(extra, a, -1, false, digest);
                } finally {
                    extra.release();
                }
            }
            if (!Arrays.equals(inputHash.digest(), digest.digest()))
                throw new IOException("sample check");
        } finally {
            out.release();
        }
    }
}
