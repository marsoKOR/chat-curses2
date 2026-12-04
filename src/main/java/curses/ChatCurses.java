package curses;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import javax.net.ssl.SSLSocketFactory;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.*;

public class ChatCurses implements ClientModInitializer {
    static final String CHANNEL = "plmarso";
    // Keep this false until server staff say the mod is allowed.
    static final boolean ALLOW_MULTIPLAYER = false;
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
        if (ticks % 10 == 0) show(mc);
        ticks--;
    }

    private void show(Minecraft mc) {
        int seconds = ticks / 20;
        String text;
        if (voting) {
            StringBuilder b = new StringBuilder("Vote: ");
            for (int i = 0; i < 3; i++) {
                b.append(i + 1).append(") ").append(options.get(i).label)
                 .append(" [").append(count(i)).append("]  ");
            }
            text = b.append(seconds).append("s").toString();
        } else if (active != null) {
            text = "CURSED: " + active.label + " " + seconds + "s";
        } else {
            text = "Next vote in " + seconds + "s";
        }
        mc.player.displayClientMessage(Component.literal(text), true);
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
