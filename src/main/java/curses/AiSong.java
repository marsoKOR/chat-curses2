package curses;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

/** /aisong <name> plays note block sounds that only you (and your stream) hear. */
public class AiSong implements ClientModInitializer {
    private static final String[] INSTRUMENTS = {
            "harp", "bass", "basedrum", "snare", "hat", "guitar", "flute", "bell", "chime",
            "xylophone", "iron_xylophone", "cow_bell", "didgeridoo", "bit", "banjo", "pling"};

    private final Path folder = FabricLoader.getInstance().getConfigDir().resolve("aisong");
    private Songs.Song song;
    private double position;
    private int next;

    @Override
    public void onInitializeClient() {
        try {
            Files.createDirectories(folder);
        } catch (IOException e) {
            System.out.println("AiSong: could not create " + folder);
        }
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                ClientCommandManager.literal("aisong")
                        .executes(c -> list(c.getSource()))
                        .then(ClientCommandManager.argument("name", StringArgumentType.greedyString())
                                .executes(c -> play(c.getSource(), StringArgumentType.getString(c, "name"))))));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private Map<String, Path> files() {
        Map<String, Path> found = new TreeMap<>();
        try (Stream<Path> all = Files.list(folder)) {
            all.forEach(p -> {
                String name = p.getFileName().toString().toLowerCase(Locale.ROOT);
                if (name.endsWith(".nbs")) found.put(name.substring(0, name.length() - 4), p);
            });
        } catch (IOException e) {
            System.out.println("AiSong: could not read " + folder);
        }
        return found;
    }

    private int list(FabricClientCommandSource source) {
        List<String> names = new ArrayList<>(Songs.builtIn().keySet());
        names.addAll(files().keySet());
        source.sendFeedback(Component.literal("Songs: " + String.join(", ", names)));
        source.sendFeedback(Component.literal("/aisong <name> to play, /aisong stop to stop"));
        return 1;
    }

    private int play(FabricClientCommandSource source, String wanted) {
        String query = wanted.trim().toLowerCase(Locale.ROOT);
        if (query.equals("stop")) {
            song = null;
            source.sendFeedback(Component.literal("Stopped"));
            return 1;
        }
        if (query.equals("list")) return list(source);

        Map<String, Songs.Song> builtIn = Songs.builtIn();
        Map<String, Path> files = files();
        List<String> names = new ArrayList<>(files.keySet());
        names.addAll(builtIn.keySet());
        String match = names.stream().filter(n -> n.equals(query)).findFirst()
                .or(() -> names.stream().filter(n -> n.contains(query)).findFirst())
                .orElse(null);
        if (match == null) {
            source.sendError(Component.literal("No song called \"" + wanted + "\". Type /aisong to see the list."));
            return 0;
        }
        try {
            song = files.containsKey(match)
                    ? Songs.readNbs(Files.readAllBytes(files.get(match)))
                    : builtIn.get(match);
        } catch (IOException e) {
            source.sendError(Component.literal("Could not read that song file"));
            return 0;
        }
        position = 0;
        next = 0;
        source.sendFeedback(Component.literal("Now playing: " + match));
        return 1;
    }

    private void tick(Minecraft mc) {
        if (song == null) return;
        if (mc.player == null) {
            song = null;
            return;
        }
        while (next < song.notes().size() && song.notes().get(next).tick() <= position) {
            Songs.Note note = song.notes().get(next++);
            if (note.instrument() >= INSTRUMENTS.length) continue; // custom instruments are skipped
            int key = note.key();
            while (key < 33) key += 12;
            while (key > 57) key -= 12;
            float pitch = (float) Math.pow(2, (key - 45) / 12.0);
            SoundEvent sound = SoundEvent.createVariableRangeEvent(
                    Identifier.withDefaultNamespace("block.note_block." + INSTRUMENTS[note.instrument()]));
            mc.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, note.volume()));
        }
        position += song.ticksPerSecond() / 20.0;
        if (next >= song.notes().size()) song = null;
    }
}
