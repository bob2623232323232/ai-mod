package dev.sixbell.remote;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/** Slash-command bot over Discord's gateway. Only obeys the owner in one channel. */
public class Discord {
    private static final String API = "https://discord.com/api/v10";

    private final HttpClient http = HttpClient.newHttpClient();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "remote-control-discord");
        t.setDaemon(true);
        return t;
    });
    private final String token, channel, owner;
    private final BiConsumer<String, String> onCommand;
    private volatile WebSocket socket;
    private volatile boolean closed;
    private volatile Integer sequence;
    private ScheduledFuture<?> heartbeat;
    public volatile String status = "Connecting...";
    public volatile String appId;

    public Discord(String token, String channel, String owner, BiConsumer<String, String> onCommand) {
        this.token = token;
        this.channel = channel;
        this.owner = owner;
        this.onCommand = onCommand;
    }

    public boolean online() {
        return status.startsWith("Online");
    }

    public void start() {
        http.newWebSocketBuilder()
                .buildAsync(URI.create("wss://gateway.discord.gg/?v=10&encoding=json"), new Listener())
                .whenComplete((ws, error) -> {
                    if (error != null) retry();
                    else if (closed) ws.abort();
                    else socket = ws;
                });
    }

    public void stop() {
        closed = true;
        status = "Offline";
        timer.shutdownNow();
        if (socket != null) socket.abort();
    }

    private synchronized void retry() {
        if (closed) return;
        status = "Reconnecting...";
        if (heartbeat != null) heartbeat.cancel(false);
        if (socket != null) socket.abort();
        socket = null;
        sequence = null;
        timer.schedule(this::start, 5, TimeUnit.SECONDS);
    }

    private synchronized void frame(WebSocket ws, int op, JsonElement data) {
        JsonObject o = new JsonObject();
        o.addProperty("op", op);
        o.add("d", data);
        ws.sendText(o.toString(), true).join();
    }

    private void beat(WebSocket ws) {
        frame(ws, 1, sequence == null ? com.google.gson.JsonNull.INSTANCE : new com.google.gson.JsonPrimitive(sequence));
    }

    private class Listener implements WebSocket.Listener {
        private final StringBuilder buffer = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                String text = buffer.toString();
                buffer.setLength(0);
                try {
                    handle(ws, JsonParser.parseString(text).getAsJsonObject());
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
            if (code == 4004) {
                stop();
                status = "Bad bot token";
            } else {
                retry();
            }
            return null;
        }

        @Override
        public void onError(WebSocket ws, Throwable error) {
            retry();
        }
    }

    private void handle(WebSocket ws, JsonObject msg) {
        int op = msg.get("op").getAsInt();
        if (msg.has("s") && !msg.get("s").isJsonNull()) sequence = msg.get("s").getAsInt();
        if (op == 10) {
            long every = msg.getAsJsonObject("d").get("heartbeat_interval").getAsLong();
            heartbeat = timer.scheduleAtFixedRate(() -> beat(ws), every / 2, every, TimeUnit.MILLISECONDS);
            JsonObject props = new JsonObject();
            props.addProperty("os", "windows");
            props.addProperty("browser", "remote-control");
            props.addProperty("device", "remote-control");
            JsonObject d = new JsonObject();
            d.addProperty("token", token);
            d.addProperty("intents", 0);
            d.add("properties", props);
            frame(ws, 2, d);
        } else if (op == 1) {
            beat(ws);
        } else if (op == 7 || op == 9) {
            retry();
        } else if (op == 0) {
            String type = msg.get("t").getAsString();
            JsonObject d = msg.getAsJsonObject("d");
            if (type.equals("READY")) {
                appId = d.getAsJsonObject("application").get("id").getAsString();
                status = "Online as " + d.getAsJsonObject("user").get("username").getAsString();
                register();
            } else if (type.equals("INTERACTION_CREATE") && d.get("type").getAsInt() == 2) {
                interaction(d);
            }
        }
    }

    private void interaction(JsonObject d) {
        JsonObject user = d.has("member")
                ? d.getAsJsonObject("member").getAsJsonObject("user")
                : d.getAsJsonObject("user");
        String url = API + "/interactions/" + d.get("id").getAsString() + "/"
                + d.get("token").getAsString() + "/callback";
        if (!user.get("id").getAsString().equals(owner) || !d.get("channel_id").getAsString().equals(channel)) {
            reply(url, "You can't use this bot here.");
            return;
        }
        JsonObject data = d.getAsJsonObject("data");
        String name = data.get("name").getAsString();
        String value = "";
        if (data.has("options")) {
            value = data.getAsJsonArray("options").get(0).getAsJsonObject().get("value").getAsString();
        }
        reply(url, ("Running /" + name + " " + value).trim());
        onCommand.accept(name, value);
    }

    private void reply(String url, String text) {
        JsonObject data = new JsonObject();
        data.addProperty("content", text);
        data.addProperty("flags", 64); // only the sender sees it
        JsonObject body = new JsonObject();
        body.addProperty("type", 4);
        body.add("data", data);
        post(json(url).POST(HttpRequest.BodyPublishers.ofString(body.toString())).build());
    }

    private static JsonObject command(String name, String description, String option) {
        JsonObject c = new JsonObject();
        c.addProperty("name", name);
        c.addProperty("description", description);
        if (option != null) {
            JsonObject o = new JsonObject();
            o.addProperty("type", 3);
            o.addProperty("name", option);
            o.addProperty("description", option);
            o.addProperty("required", option.equals("text") || option.equals("direction") || option.equals("number"));
            JsonArray options = new JsonArray();
            options.add(o);
            c.add("options", options);
        }
        return c;
    }

    private void register() {
        JsonArray all = new JsonArray();
        for (String n : new String[]{"move", "walk", "back", "left", "right", "sprint", "sneak", "mine"}) {
            all.add(command(n, "Hold " + n, "seconds"));
        }
        for (String n : new String[]{"jump", "hit", "use", "drop", "stop"}) all.add(command(n, n, null));
        all.add(command("turn", "Turn (negative is left)", "degrees"));
        all.add(command("look", "Look up or down", "direction"));
        all.add(command("slot", "Pick hotbar slot 1-9", "number"));
        all.add(command("say", "Speak in voice chat", "text"));
        all.add(command("chat", "Send game chat or a /command", "text"));
        all.add(command("ss", "Send a screenshot", null));
        post(json(API + "/applications/" + appId + "/commands")
                .PUT(HttpRequest.BodyPublishers.ofString(all.toString())).build());
    }

    private HttpRequest.Builder json(String url) {
        return HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", "Bot " + token)
                .header("User-Agent", "DiscordBot (remote-control, 1.0)")
                .header("Content-Type", "application/json");
    }

    private String messages() {
        return API + "/channels/" + channel + "/messages";
    }

    public void send(String text) {
        JsonObject body = new JsonObject();
        body.addProperty("content", text);
        post(json(messages()).POST(HttpRequest.BodyPublishers.ofString(body.toString())).build());
    }

    public void sendImage(Path png) {
        try {
            String b = "----remotecontrol" + System.nanoTime();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(("--" + b + "\r\nContent-Disposition: form-data; name=\"files[0]\"; filename=\"screen.png\"\r\n"
                    + "Content-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(Files.readAllBytes(png));
            out.write(("\r\n--" + b + "--\r\n").getBytes(StandardCharsets.UTF_8));
            Files.deleteIfExists(png);
            post(HttpRequest.newBuilder(URI.create(messages()))
                    .header("Authorization", "Bot " + token)
                    .header("User-Agent", "DiscordBot (remote-control, 1.0)")
                    .header("Content-Type", "multipart/form-data; boundary=" + b)
                    .POST(HttpRequest.BodyPublishers.ofByteArrays(List.of(out.toByteArray()))).build());
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private void post(HttpRequest req) {
        http.sendAsync(req, HttpResponse.BodyHandlers.discarding()).thenAccept(r -> {
            if (r.statusCode() >= 300) System.out.println("[RemoteControl] Discord returned " + r.statusCode());
        });
    }
}
