package dev.forma.launcher;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** The colors of a video over time, 9 by 19 for each scene, noted once so that nothing has to look at the screen later. */
final class Scenes {
    static final int ACROSS = 9, DOWN = 19;
    private static final int MOST = 2000, SETTLE = 200;

    final int width, height;
    private final List<Integer> starts = new ArrayList<>();
    private final List<int[]> colors = new ArrayList<>();

    Scenes(int width, int height) {
        this.width = width;
        this.height = height;
    }

    /** Whether the glass should change: a new scene at once, small movements inside it at most once a second. */
    static boolean turned(int[] now, int[] before, long since) {
        int change = change(now, before);
        return change >= 7 || change >= 1 && since >= 1000;
    }

    /** The average difference between two pictures, from 0 to 255: a cut gives 60 or more, movement inside a scene 1 to 6. */
    private static int change(int[] a, int[] b) {
        if (b == null) return 255;
        int sum = 0;
        for (int i = 0; i < a.length; i++) {
            for (int shift = 0; shift < 24; shift += 8) sum += Math.abs((a[i] >> shift & 255) - (b[i] >> shift & 255));
        }
        return sum / (a.length * 3);
    }

    void note(int millis, int[] now) {
        int last = colors.size() - 1;
        if (last >= 0 && millis - starts.get(last) < SETTLE && change(now, colors.get(last)) >= 7) {
            colors.set(last, now); // still the same cut, which often takes a few frames
            return;
        }
        if (last + 1 < MOST && (last < 0 || turned(now, colors.get(last), millis - starts.get(last)))) {
            starts.add(millis);
            colors.add(now);
        }
    }

    int size() {
        return starts.size();
    }

    int[] colors(int scene) {
        return colors.get(scene);
    }

    /** The scene on screen at a moment of the video. */
    int at(int millis) {
        int scene = 0;
        while (scene + 1 < starts.size() && starts.get(scene + 1) <= millis) scene++;
        return scene;
    }

    /** Milliseconds until the scene after this one, which may be the first of the next round. */
    int wait(int scene, int millis, int duration) {
        return (scene + 1 < starts.size() ? starts.get(scene + 1) : duration) - millis;
    }

    void write(File file) throws IOException {
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file)))) {
            out.writeInt(width);
            out.writeInt(height);
            out.writeInt(starts.size());
            for (int i = 0; i < starts.size(); i++) {
                out.writeInt(starts.get(i));
                for (int color : colors.get(i)) out.writeInt(color);
            }
        }
    }

    /** Null when the video was not prepared. */
    static Scenes read(File file) {
        if (file.length() == 0) return null;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            Scenes scenes = new Scenes(in.readInt(), in.readInt());
            int count = in.readInt();
            if (count < 1 || count > MOST || scenes.width < 1 || scenes.height < 1) return null;
            for (int i = 0; i < count; i++) {
                scenes.starts.add(in.readInt());
                int[] now = new int[ACROSS * DOWN];
                for (int k = 0; k < now.length; k++) now[k] = in.readInt();
                scenes.colors.add(now);
            }
            return scenes;
        } catch (IOException e) {
            return null;
        }
    }
}
