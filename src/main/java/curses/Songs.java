package curses;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Songs: a few public-domain tunes, plus a reader for Note Block Studio (.nbs) files. */
final class Songs {
    /** key 33..57 is the normal note block range. */
    record Note(int tick, int instrument, int key, float volume) {}
    record Song(double ticksPerSecond, List<Note> notes) {}

    static Map<String, Song> builtIn() {
        Map<String, Song> songs = new LinkedHashMap<>();
        songs.put("twinkle twinkle", tune("C C G G A A G- F F E E D D C-"));
        songs.put("ode to joy", tune("E E F G G F E D C C D E E. d D-"));
        songs.put("frere jacques", tune("C D E C C D E C E F G- E F G-"));
        return songs;
    }

    // Letters are notes. "-" holds for two beats, "." for one and a half, lowercase d is a short D.
    private static Song tune(String text) {
        List<Note> notes = new ArrayList<>();
        int tick = 0;
        for (String word : text.split(" ")) {
            int key = switch (Character.toUpperCase(word.charAt(0))) {
                case 'C' -> 39;
                case 'D' -> 41;
                case 'E' -> 43;
                case 'F' -> 44;
                case 'G' -> 46;
                case 'A' -> 48;
                default -> 49;
            };
            notes.add(new Note(tick, 0, key, 1f));
            tick += word.endsWith("-") ? 4 : word.endsWith(".") ? 3 : Character.isLowerCase(word.charAt(0)) ? 1 : 2;
        }
        return new Song(5, notes);
    }

    static Song readNbs(byte[] data) throws IOException {
        try {
            ByteBuffer in = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            int version = 0;
            if (in.getShort() == 0) {          // new format starts with a zero
                version = in.get();
                in.get();                      // vanilla instrument count
                if (version >= 3) in.getShort();
            }
            in.getShort();                     // layer count
            for (int i = 0; i < 4; i++) skipString(in);
            double tps = in.getShort() / 100.0;
            in.position(in.position() + 3 + 5 * 4);
            skipString(in);
            if (version >= 4) in.position(in.position() + 4);

            List<Note> notes = new ArrayList<>();
            int tick = -1;
            int jump;
            while ((jump = in.getShort()) != 0) {
                tick += jump;
                while (in.getShort() != 0) {
                    int instrument = in.get() & 0xFF;
                    int key = in.get() & 0xFF;
                    float volume = 1f;
                    if (version >= 4) {
                        volume = (in.get() & 0xFF) / 100f;
                        in.get();              // panning
                        in.getShort();         // fine pitch
                    }
                    notes.add(new Note(tick, instrument, key, volume));
                }
            }
            if (tps <= 0 || notes.isEmpty()) throw new IOException("empty song");
            return new Song(tps, notes);
        } catch (RuntimeException e) {
            throw new IOException("broken song file", e);
        }
    }

    private static void skipString(ByteBuffer in) {
        int length = in.getInt();
        in.position(in.position() + length);
    }
}
