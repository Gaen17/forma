package dev.forma.launcher;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.view.Surface;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Makes a video ready to be a wallpaper, once: cut to the shape of the screen, no larger than it, at most 30 frames a
 * second and without sound. Android can then play it straight to the wallpaper, with no drawing of ours for each frame.
 */
final class FilmPrep {
    private static final int WAIT = 10_000, CLOSEST = 25_000; // microseconds
    private final MediaExtractor from = new MediaExtractor();
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private MediaCodec decoder, encoder;
    private MediaMuxer to;
    private Projector projector;
    private Surface sheet;
    private int track = -1;
    private boolean written;

    /** Writes the new video and returns its scenes. Blocks for a while: never call it on the main thread. */
    static Scenes run(File film, File out, int screenWidth, int screenHeight) throws IOException {
        FilmPrep prep = new FilmPrep();
        try {
            return prep.convert(film, out, screenWidth, screenHeight);
        } catch (RuntimeException e) { // codecs report almost everything this way
            throw new IOException(e);
        } finally {
            prep.close();
        }
    }

    private Scenes convert(File film, File out, int screenWidth, int screenHeight) throws IOException {
        from.setDataSource(film.getPath());
        MediaFormat source = null;
        for (int i = 0; i < from.getTrackCount() && source == null; i++) {
            MediaFormat one = from.getTrackFormat(i);
            if (!String.valueOf(one.getString(MediaFormat.KEY_MIME)).startsWith("video/")) continue;
            from.selectTrack(i);
            source = one;
        }
        if (source == null) throw new IOException("No video track");

        boolean turned = source.getInteger(MediaFormat.KEY_ROTATION, 0) % 180 != 0;
        int w = source.getInteger(MediaFormat.KEY_WIDTH), h = source.getInteger(MediaFormat.KEY_HEIGHT);
        int wide = turned ? h : w, tall = turned ? w : h;
        double shape = screenWidth / (double) screenHeight, keepWide = Math.min(wide, tall * shape);
        int across = even(Math.min(screenWidth, keepWide));
        Scenes scenes = new Scenes(across, even(across / shape));

        MediaFormat target = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, scenes.width, scenes.height);
        target.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        target.setInteger(MediaFormat.KEY_BIT_RATE, Math.max(2_000_000, Math.min(14_000_000, scenes.width * scenes.height * 6)));
        target.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
        target.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        encoder.configure(target, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        sheet = encoder.createInputSurface();
        encoder.start();

        Semaphore drawn = new Semaphore(0);
        Exception[] failed = new Exception[1];
        projector = new Projector(sheet, () -> failed[0] = new IOException("Cannot draw"), (colors, nanos) -> {
            scenes.note((int) (nanos / 1_000_000), colors);
            drawn.release();
        });
        projector.shape(wide, tall);
        int light = source.getInteger(MediaFormat.KEY_COLOR_TRANSFER, 0);
        if (light == MediaFormat.COLOR_TRANSFER_ST2084 || light == MediaFormat.COLOR_TRANSFER_HLG) // decoders refuse it for ordinary videos
            source.setInteger(MediaFormat.KEY_COLOR_TRANSFER_REQUEST, MediaFormat.COLOR_TRANSFER_SDR_VIDEO);
        decoder = MediaCodec.createDecoderByType(source.getString(MediaFormat.KEY_MIME));
        decoder.configure(source, projector.input, null, 0);
        decoder.start();
        to = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

        long first = -1, kept = -1;
        boolean fed = false, decoded = false, done = false;
        while (!done) {
            if (!fed) fed = feed();
            if (!decoded) {
                int slot = decoder.dequeueOutputBuffer(info, WAIT);
                if (slot >= 0) {
                    decoded = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    if (first < 0) first = info.presentationTimeUs;
                    long time = info.presentationTimeUs - first;
                    boolean keep = info.size > 0 && (kept < 0 || time - kept >= CLOSEST);
                    if (keep) {
                        kept = time;
                        decoder.releaseOutputBuffer(slot, time * 1000);
                        await(drawn, failed);
                    } else decoder.releaseOutputBuffer(slot, false);
                    if (decoded) encoder.signalEndOfInputStream();
                }
            }
            done = drain(decoded ? WAIT : 0);
        }
        to.stop();
        if (!written || scenes.size() == 0) throw new IOException("Empty video");
        return scenes;
    }

    private boolean feed() {
        int slot = decoder.dequeueInputBuffer(0);
        if (slot < 0) return false;
        int size = from.readSampleData(decoder.getInputBuffer(slot), 0);
        decoder.queueInputBuffer(slot, 0, Math.max(0, size), Math.max(0, from.getSampleTime()), size < 0 ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
        if (size >= 0) from.advance();
        return size < 0;
    }

    /** Waits for the frame to be drawn, emptying the encoder meanwhile: a full one would block the drawing. */
    private void await(Semaphore drawn, Exception[] failed) throws IOException {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        try {
            while (!drawn.tryAcquire(4, TimeUnit.MILLISECONDS)) {
                if (failed[0] != null) throw new IOException(failed[0]);
                if (System.nanoTime() > limit) throw new IOException("The drawing stopped");
                drain(0);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }

    /** Moves what the encoder has ready to the file. True at the end of the video. */
    private boolean drain(long wait) {
        MediaCodec.BufferInfo piece = new MediaCodec.BufferInfo();
        while (true) {
            int slot = encoder.dequeueOutputBuffer(piece, wait);
            if (slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track = to.addTrack(encoder.getOutputFormat());
                to.start();
            } else if (slot >= 0) {
                ByteBuffer bytes = encoder.getOutputBuffer(slot);
                if (piece.size > 0 && (piece.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                    to.writeSampleData(track, bytes, piece);
                    written = true;
                }
                encoder.releaseOutputBuffer(slot, false);
                if ((piece.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return true;
            } else return false;
        }
    }

    /** Encoders want sizes in steps of 16; the small difference in shape cannot be seen. */
    private static int even(double size) {
        return Math.max(16, (int) Math.round(size / 16) * 16);
    }

    private void close() {
        for (MediaCodec codec : new MediaCodec[]{decoder, encoder}) if (codec != null) codec.release();
        if (projector != null) projector.release();
        if (sheet != null) sheet.release();
        try {
            if (to != null) to.release();
        } catch (RuntimeException e) { // a file without frames cannot be closed properly, and it is thrown away
            android.util.Log.w("Forma", "Unfinished video", e);
        }
        from.release();
    }
}
