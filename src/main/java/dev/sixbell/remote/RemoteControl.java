package dev.sixbell.remote;

import com.mojang.blaze3d.platform.NativeImage;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.resources.Identifier;
import com.mojang.blaze3d.platform.InputConstants;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

public class RemoteControl implements ClientModInitializer {
    private final Map<KeyMapping, Integer> held = new HashMap<>();
    private final Deque<String> activity = new ArrayDeque<>();
    private Properties cfg;
    private KeyMapping menuKey;
    Discord discord;
    private Voice voice;

    @Override
    public void onInitializeClient() {
        cfg = loadConfig();
        voice = new Voice(get("voiceDevice"));
        menuKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.remote-control.menu",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT,
                KeyMapping.Category.register(Identifier.fromNamespaceAndPath("remote-control", "main"))));
        ClientTickEvents.START_CLIENT_TICK.register(this::tick);
        connect();
    }

    String get(String key) {
        return cfg.getProperty(key, key.equals("voiceDevice") ? "CABLE Input" : "").trim();
    }

    void set(String key, String value) {
        cfg.setProperty(key, value);
        if (key.equals("voiceDevice")) voice = new Voice(value);
        try (Writer w = Files.newBufferedWriter(configFile())) {
            cfg.store(w, "Never share botToken");
        } catch (IOException e) {
            log("Could not save settings");
        }
    }

    void connect() {
        disconnect();
        if (get("botToken").isEmpty() || get("channelId").isEmpty() || get("ownerId").isEmpty()) {
            log("Fill in all three setup boxes");
            return;
        }
        discord = new Discord(get("botToken"), get("channelId"), get("ownerId"),
                (name, value) -> Minecraft.getInstance().execute(() -> run(name, value)));
        discord.start();
        log("Connecting...");
    }

    void disconnect() {
        if (discord != null) discord.stop();
        discord = null;
    }

    void log(String text) {
        activity.addLast(LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + "  " + text);
        while (activity.size() > 8) activity.removeFirst();
    }

    List<String> activity() {
        return List.copyOf(activity);
    }

    private Path configFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("remote-control.properties");
    }

    private Properties loadConfig() {
        Properties p = new Properties();
        if (Files.exists(configFile())) {
            try (Reader r = Files.newBufferedReader(configFile())) {
                p.load(r);
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        return p;
    }

    private void reply(String text) {
        log(text);
        if (discord != null) discord.send(text);
    }

    private void tick(Minecraft mc) {
        if (discord != null) mc.options.pauseOnLostFocus = false;
        while (menuKey.consumeClick()) mc.setScreen(new MenuScreen(this));
        held.entrySet().removeIf(entry -> {
            int left = entry.getValue() - 1;
            entry.setValue(left);
            entry.getKey().setDown(left > 0);
            return left <= 0;
        });
    }

    private void hold(KeyMapping key, double secs) {
        held.put(key, (int) (Math.max(0.1, Math.min(secs, 30)) * 20));
    }

    private void click(KeyMapping key) {
        KeyMapping.click(KeyBindingHelper.getBoundKeyOf(key));
    }

    private static double num(String s, double fallback) {
        try {
            double d = Double.parseDouble(s);
            return Double.isFinite(d) ? d : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    void run(String cmd, String arg) {
        Minecraft mc = Minecraft.getInstance();
        log(("/" + cmd + " " + arg).trim());
        if (cmd.equals("say")) { voice.say(arg, t -> mc.execute(() -> reply(t))); return; }
        if (cmd.equals("ss")) { screenshot(mc); return; }
        if (mc.player == null) { reply("Not in a world."); return; }

        var o = mc.options;
        switch (cmd) {
            case "move", "walk", "forward" -> hold(o.keyUp, num(arg, 2));
            case "back" -> hold(o.keyDown, num(arg, 2));
            case "left" -> hold(o.keyLeft, num(arg, 2));
            case "right" -> hold(o.keyRight, num(arg, 2));
            case "sprint", "run" -> { hold(o.keyUp, num(arg, 3)); hold(o.keySprint, num(arg, 3)); }
            case "jump" -> hold(o.keyJump, 0.3);
            case "sneak", "crouch" -> hold(o.keyShift, num(arg, 3));
            case "mine" -> hold(o.keyAttack, num(arg, 3));
            case "hit" -> click(o.keyAttack);
            case "use" -> click(o.keyUse);
            case "drop" -> click(o.keyDrop);
            case "turn" -> mc.player.setYRot(mc.player.getYRot() + (float) num(arg, 90));
            case "look" -> {
                String[] a = arg.split("\\s+");
                float deg = (float) num(a.length > 1 ? a[1] : "", 30);
                float pitch = mc.player.getXRot() + (a[0].equalsIgnoreCase("up") ? -deg : deg);
                mc.player.setXRot(Math.max(-90, Math.min(90, pitch)));
            }
            case "slot" -> {
                int n = (int) num(arg, 0);
                if (n >= 1 && n <= 9) mc.player.getInventory().setSelectedSlot(n - 1);
            }
            case "chat" -> {
                if (arg.startsWith("/")) mc.player.connection.sendCommand(arg.substring(1));
                else if (!arg.isEmpty()) mc.player.connection.sendChat(arg);
            }
            case "stop" -> {
                held.keySet().forEach(k -> k.setDown(false));
                held.clear();
            }
            default -> reply("Unknown command.");
        }
    }

    private void screenshot(Minecraft mc) {
        Screenshot.takeScreenshot(mc.getMainRenderTarget(), (NativeImage image) -> {
            try (image) {
                Path file = Files.createTempFile("remote-ss", ".png");
                image.writeToFile(file);
                if (discord != null) discord.sendImage(file);
            } catch (IOException e) {
                reply("Screenshot failed: " + e.getMessage());
            }
        });
    }
}
