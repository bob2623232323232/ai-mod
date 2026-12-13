package dev.sixbell.remote;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

public class MenuScreen extends Screen {
    private static final int BG = 0xF010151C, SIDE = 0xFF151C24, CARD = 0xFF1A222B, LINE = 0xFF2A3744,
            BLUE = 0xFF4DB2E6, RED = 0xFFCC4B47, GREEN = 0xFF55DD6B, WHITE = 0xFFEDE8E0, GRAY = 0xFF7D8790;
    private static final int W = 440, H = 250;
    private static final String[] TABS = {"Bot", "Voice", "Help"};

    private record Button(int x, int y, int w, int h, Runnable action) {}

    private final RemoteControl mod;
    private final List<Button> buttons = new ArrayList<>();
    private int tab, left, top;
    private EditBox tokenBox, channelBox, ownerBox, deviceBox, messageBox;

    public MenuScreen(RemoteControl mod) {
        super(Component.literal("Remote Control"));
        this.mod = mod;
    }

    @Override
    protected void init() {
        left = (width - W) / 2;
        top = (height - H) / 2;
        tokenBox = channelBox = ownerBox = deviceBox = messageBox = null;
        if (tab == 0) {
            tokenBox = box(52, 101, 184, "", mod.get("botToken").isEmpty() ? "Paste bot token" : "Saved (paste to replace)");
            channelBox = box(52, 130, 184, mod.get("channelId"), "Channel ID");
            ownerBox = box(52, 159, 184, mod.get("ownerId"), "Your user ID");
            messageBox = box(258, 184, 122, "", "Message to Discord");
        } else if (tab == 1) {
            deviceBox = box(52, 101, 184, mod.get("voiceDevice"), "CABLE Input");
            messageBox = box(258, 184, 122, "", "Text to speak");
        }
    }

    private EditBox box(int x, int y, int w, String value, String hint) {
        EditBox b = new EditBox(font, left + x, top + y, w, 14, Component.literal(hint));
        b.setMaxLength(200);
        b.setValue(value);
        b.setHint(Component.literal(hint));
        return addRenderableWidget(b);
    }

    private void saveAndConnect() {
        if (tokenBox != null) {
            if (!tokenBox.getValue().isBlank()) mod.set("botToken", tokenBox.getValue().trim());
            mod.set("channelId", channelBox.getValue().trim());
            mod.set("ownerId", ownerBox.getValue().trim());
        }
        mod.connect();
    }

    private void rect(GuiGraphics g, int x, int y, int w, int h, int fill, int border) {
        g.fill(left + x, top + y, left + x + w, top + y + h, border);
        g.fill(left + x + 1, top + y + 1, left + x + w - 1, top + y + h - 1, fill);
    }

    private void text(GuiGraphics g, String s, int x, int y, int color) {
        g.drawString(font, s, left + x, top + y, color);
    }

    private void button(GuiGraphics g, String label, int x, int y, int w, int color, Runnable action) {
        rect(g, x, y, w, 18, color, color);
        g.drawString(font, label, left + x + (w - font.width(label)) / 2, top + y + 5, WHITE);
        buttons.add(new Button(left + x, top + y, w, 18, action));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        buttons.clear();
        boolean online = mod.discord != null && mod.discord.online();
        String status = mod.discord == null ? "Not connected" : mod.discord.status;

        rect(g, 0, 0, W, H, BG, BLUE);
        rect(g, 6, 6, 30, H - 12, SIDE, SIDE);
        String[] icons = {"B", "V", "?"};
        for (int i = 0; i < 3; i++) {
            int t = i;
            button(g, icons[i], 10, 40 + i * 24, 22, i == tab ? BLUE : SIDE, () -> open(t));
        }

        text(g, "Discord", 44, 10, WHITE);
        int tx = 44;
        for (int i = 0; i < 3; i++) {
            int t = i;
            button(g, TABS[i], tx, 24, 40, i == tab ? BLUE : LINE, () -> open(t));
            tx += 44;
        }
        text(g, online ? "Bot online" : "Bot offline", W - 92, 10, online ? GREEN : RED);
        button(g, "x", W - 24, 6, 16, LINE, this::onClose);

        rect(g, 44, 46, W - 52, 32, CARD, LINE);
        text(g, online ? "Bot online" : "Bot offline", 54, 52, WHITE);
        text(g, status, 54, 64, online ? GREEN : GRAY);
        button(g, "Copy invite", W - 190, 53, 84, LINE, () -> {
            if (mod.discord != null && mod.discord.appId != null) {
                minecraft.keyboardHandler.setClipboard("https://discord.com/oauth2/authorize?client_id="
                        + mod.discord.appId + "&scope=bot+applications.commands&permissions=101376");
                mod.log("Invite copied");
            } else {
                mod.log("Connect first");
            }
        });
        button(g, mod.discord == null ? "Connect" : "Disconnect", W - 100, 53, 84,
                mod.discord == null ? BLUE : RED, () -> {
                    if (mod.discord == null) saveAndConnect();
                    else mod.disconnect();
                });

        rect(g, 44, 82, 202, 128, CARD, LINE);
        rect(g, 250, 82, W - 258, 128, CARD, LINE);
        if (tab == 0) {
            text(g, "Setup", 52, 88, WHITE);
            text(g, "Bot token (hidden once saved)", 90, 88, GRAY);
            text(g, "Channel ID", 52, 119, GRAY);
            text(g, "Only obey this user ID", 52, 148, GRAY);
            button(g, "Save", 52, 184, 184, BLUE, this::saveAndConnect);
        } else if (tab == 1) {
            text(g, "Voice device", 52, 88, WHITE);
            text(g, "Set voice chat mic to CABLE Output", 52, 122, GRAY);
            button(g, "Save", 52, 140, 90, BLUE, () -> mod.set("voiceDevice", deviceBox.getValue().trim()));
            button(g, "Test voice", 146, 140, 90, LINE, () -> mod.run("say", "testing, can you hear me"));
        } else {
            String[] help = {"/move /walk /back /left /right", "/sprint /jump /sneak", "/turn /look /slot",
                    "/hit /use /mine /drop", "/say /chat /ss /stop"};
            text(g, "Commands", 52, 88, WHITE);
            for (int i = 0; i < help.length; i++) text(g, help[i], 52, 104 + i * 14, BLUE);
        }

        text(g, "Activity", 258, 88, WHITE);
        List<String> log = mod.activity();
        for (int i = 0; i < log.size(); i++) {
            text(g, font.plainSubstrByWidth(log.get(i), W - 274), 258, 101 + i * 10, GRAY);
        }
        if (messageBox != null) {
            button(g, "Send", W - 50, 182, 36, LINE, () -> {
                String s = messageBox.getValue().trim();
                if (s.isEmpty()) return;
                if (tab == 1) mod.run("say", s);
                else if (mod.discord != null) mod.discord.send(s);
                messageBox.setValue("");
            });
        }

        button(g, "Stop moving", W - 128, 220, 120, BLUE, () -> mod.run("stop", ""));
        text(g, "Right Shift opens menu", 44, 226, GRAY);
        super.render(g, mouseX, mouseY, delta);
    }

    private void open(int t) {
        tab = t;
        rebuildWidgets();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        for (Button b : List.copyOf(buttons)) {
            if (event.x() >= b.x && event.x() < b.x + b.w && event.y() >= b.y && event.y() < b.y + b.h) {
                b.action.run();
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
