package curses;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.Identifier;

import javax.net.ssl.SSLSocketFactory;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.*;

public class ChatCurses implements ClientModInitializer {
    static final String CHANNEL = "plmarso";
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
        Thread chat = new Thread(this::readChat, "chat-curses-twitch");
        chat.setDaemon(true);
        chat.start();
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("chatcurses", "box"),
                (graphics, delta) -> draw(graphics));
        ClientTickEvents.START_CLIENT_TICK.register(this::block);
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        ClientLifecycleEvents.CLIENT_STOPPING.register(this::lift);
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
        block(mc);
        if (mc.player == null || (!ALLOW_MULTIPLAYER && !mc.hasSingleplayerServer())) {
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
            try (var socket = SSLSocketFactory.getDefault().createSocket("irc.chat.twitch.tv", 6697);
                 var in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                 var out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8))) {
                out.print("NICK justinfan" + (1000 + new Random().nextInt(9000)) + "\r\n");
                out.print("JOIN #" + CHANNEL + "\r\n");
                out.flush();
                String line;
                while ((line = in.readLine()) != null) {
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
