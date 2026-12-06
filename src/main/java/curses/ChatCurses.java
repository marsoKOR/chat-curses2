package curses;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.Identifier;

import javax.net.ssl.SSLSocketFactory;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.*;

public class ChatCurses implements ClientModInitializer {
    /** Twitch channel to read votes from. Empty until the player sets it. */
    static volatile String channel = "";
    private static final java.nio.file.Path CONFIG =
            net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("chatcurses.txt");
    private boolean asked = false;
    // Set to false to limit the mod to singleplayer.
    static final boolean ALLOW_MULTIPLAYER = true;
    static final int VOTE = 30, CURSED = 60, REST = 20; // seconds

    enum Curse {
        NO_JUMP("No jumping"), NO_SPRINT("No sprinting"), MAX_FOV("Max FOV"),
        MIN_FOV("Tiny FOV"), BLIND("Render distance 2");
        final String label;
        Curse(String label) { this.label = label; }
    }

    private static final Pattern VOTE_LINE =
            Pattern.compile("^:(\\w+)!\\S+ PRIVMSG #\\w+ :\\s*([123])\\s*$");

    private final Map<String, Integer> votes = new ConcurrentHashMap<>();
    private final List<Curse> options = new ArrayList<>();
    private volatile boolean voting = false;
    private Curse active = null;
    private int ticks = 0;
    private int oldValueInt;
    private double oldValueDouble;

    @Override
    public void onInitializeClient() {
        try {
            if (java.nio.file.Files.exists(CONFIG)) {
                String saved = cleanName(java.nio.file.Files.readString(CONFIG));
                if (saved != null) channel = saved;
            }
        } catch (IOException e) {
            System.out.println("Chat Curses: could not read config");
        }
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                ClientCommandManager.literal("curseschannel")
                        .executes(c -> {
                            c.getSource().sendFeedback(Component.literal(channel.isEmpty()
                                    ? "No channel set. Use /curseschannel <twitch name>"
                                    : "Reading votes from twitch.tv/" + channel));
                            return 1;
                        })
                        .then(ClientCommandManager.argument("name", StringArgumentType.greedyString())
                                .executes(c -> {
                                    String name = cleanName(StringArgumentType.getString(c, "name"));
                                    if (name == null) {
                                        c.getSource().sendError(Component.literal("That is not a valid Twitch name"));
                                        return 0;
                                    }
                                    setChannel(name);
                                    c.getSource().sendFeedback(Component.literal("Now reading votes from twitch.tv/" + name));
                                    return 1;
                                }))));
        Thread chat = new Thread(this::readChat, "chat-curses-twitch");
        chat.setDaemon(true);
        chat.start();
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("chatcurses", "box"),
                (graphics, delta) -> draw(graphics));
        ClientTickEvents.START_CLIENT_TICK.register(this::block);
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(this::lift);
    }

    /** Accepts "name", "#name" or a twitch.tv link. Returns null if it is not a valid name. */
    static String cleanName(String raw) {
        if (raw == null) return null;
        String n = raw.trim().toLowerCase(Locale.ROOT);
        int slash = n.lastIndexOf('/');
        if (slash >= 0) n = n.substring(slash + 1);
        if (n.startsWith("#") || n.startsWith("@")) n = n.substring(1);
        return n.matches("[a-z0-9_]{3,25}") ? n : null;
    }

    static void setChannel(String name) {
        channel = name;
        try {
            java.nio.file.Files.writeString(CONFIG, name);
        } catch (IOException e) {
            System.out.println("Chat Curses: could not save config");
        }
    }

    private void block(Minecraft mc) {
        if (mc.player == null) return;
        if (active == Curse.NO_JUMP) mc.options.keyJump.setDown(false);
        if (active == Curse.NO_SPRINT) {
            mc.options.keySprint.setDown(false);
            mc.player.setSprinting(false);
        }
    }

    private void tick(Minecraft mc) {
        if (!asked && channel.isEmpty() && mc.screen instanceof TitleScreen) {
            asked = true;
            mc.setScreen(new ChannelScreen(mc.screen));
        }
        block(mc);
        if (mc.player == null || channel.isEmpty() || (!ALLOW_MULTIPLAYER && !mc.hasSingleplayerServer())) {
            lift(mc);
            voting = false;
            ticks = 0;
            return;
        }
        if (ticks <= 0) {
            if (voting) {
                apply(mc, winner());
                voting = false;
                ticks = CURSED * 20;
            } else if (active != null) {
                lift(mc);
                ticks = REST * 20;
            } else {
                List<Curse> all = new ArrayList<>(List.of(Curse.values()));
                Collections.shuffle(all);
                options.clear();
                options.addAll(all.subList(0, 3));
                votes.clear();
                voting = true;
                ticks = VOTE * 20;
            }
        }
        ticks--;
    }

    private void draw(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || (!voting && active == null && ticks <= 0)) return;
        int x = 6, y = 6, w = 170;
        int h = voting ? 76 : 40;
        int seconds = (ticks + 19) / 20;

        g.fill(x - 2, y - 2, x + w + 2, y + h + 2, 0xFFA45CFF); // border
        g.fill(x, y, x + w, y + h, 0xE6160D26);                 // background

        String title = voting ? "CHAT, CURSE ME!" : active != null ? "CURSED!" : "Curse lifted";
        g.drawString(mc.font, title, x + 6, y + 6, 0xFFFFFFFF, true);
        String time = seconds + "s";
        g.drawString(mc.font, time, x + w - 6 - mc.font.width(time), y + 6, 0xFFBBBBBB, true);

        if (voting) {
            long total = Math.max(1, votes.size());
            for (int i = 0; i < 3; i++) {
                int row = y + 20 + i * 18;
                g.fill(x + 4, row, x + w - 4, row + 15, 0x33FFFFFF);
                int bar = (int) ((w - 8) * count(i) / total);
                g.fill(x + 4, row, x + 4 + bar, row + 15, 0xAAA45CFF);
                g.drawString(mc.font, (i + 1) + "  " + options.get(i).label, x + 8, row + 4, 0xFFFFFFFF, true);
                String n = String.valueOf(count(i));
                g.drawString(mc.font, n, x + w - 8 - mc.font.width(n), row + 4, 0xFFFFFFFF, true);
            }
        } else {
            String text = active != null ? active.label : "Next vote soon";
            g.drawString(mc.font, text, x + 6, y + 23, 0xFFFFDD55, true);
        }
    }

    private long count(int option) {
        return votes.values().stream().filter(v -> v == option).count();
    }

    private Curse winner() {
        long best = Math.max(count(0), Math.max(count(1), count(2)));
        List<Curse> top = new ArrayList<>();
        for (int i = 0; i < 3; i++) if (count(i) == best) top.add(options.get(i));
        return top.get(new Random().nextInt(top.size()));
    }

    private void apply(Minecraft mc, Curse curse) {
        active = curse;
        if (curse == Curse.MAX_FOV || curse == Curse.MIN_FOV) {
            oldValueInt = mc.options.fov().get();
            mc.options.fov().set(curse == Curse.MAX_FOV ? 110 : 30);
        } else if (curse == Curse.BLIND) {
            oldValueInt = mc.options.renderDistance().get();
            mc.options.renderDistance().set(2);
        }
    }

    private void lift(Minecraft mc) {
        if (active == Curse.MAX_FOV || active == Curse.MIN_FOV) mc.options.fov().set(oldValueInt);
        if (active == Curse.BLIND) mc.options.renderDistance().set(oldValueInt);
        active = null;
    }

    private void readChat() {
        while (true) {
            if (channel.isEmpty()) {
                try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
                continue;
            }
            try (var socket = SSLSocketFactory.getDefault().createSocket("irc.chat.twitch.tv", 6697);
                 var in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                 var out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))) {
                socket.setSoTimeout(2000);
                out.print("NICK justinfan" + (1000 + new Random().nextInt(9000)) + "\r\n");
                String joined = "";
                while (true) {
                    if (!joined.equals(channel)) {
                        if (!joined.isEmpty()) out.print("PART #" + joined + "\r\n");
                        joined = channel;
                        if (!joined.isEmpty()) out.print("JOIN #" + joined + "\r\n");
                        votes.clear();
                    }
                    out.flush();
                    String line;
                    try {
                        line = in.readLine();
                    } catch (java.net.SocketTimeoutException e) {
                        continue;
                    }
                    if (line == null) break;
                    if (line.startsWith("PING")) {
                        out.print("PONG :tmi.twitch.tv\r\n");
                        out.flush();
                    }
                    Matcher m = VOTE_LINE.matcher(line);
                    if (voting && m.matches()) votes.put(m.group(1), Integer.parseInt(m.group(2)) - 1);
                }
            } catch (IOException e) {
                System.out.println("Chat Curses: Twitch connection lost, retrying");
            }
            try { Thread.sleep(5000); } catch (InterruptedException e) { return; }
        }
    }
}
