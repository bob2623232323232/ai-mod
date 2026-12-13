package dev.sixbell.remote;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.LineEvent;
import javax.sound.sampled.Mixer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** Windows text-to-speech played into a virtual cable that Simple Voice Chat uses as its mic. */
public class Voice {
    private final String device;
    private final ExecutorService queue = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "remote-control-voice");
        t.setDaemon(true);
        return t;
    });

    public Voice(String device) {
        this.device = device;
    }

    public void say(String text, Consumer<String> error) {
        if (text.isBlank()) return;
        queue.submit(() -> {
            try {
                Path wav = Files.createTempFile("remote-tts", ".wav");
                // Text goes through stdin so it is never treated as PowerShell code.
                String script = "Add-Type -AssemblyName System.Speech;"
                        + "[Console]::InputEncoding=[Text.Encoding]::UTF8;"
                        + "$s=New-Object System.Speech.Synthesis.SpeechSynthesizer;"
                        + "$s.SetOutputToWaveFile('" + wav.toString().replace("'", "''") + "');"
                        + "$s.Speak([Console]::In.ReadToEnd());$s.Dispose()";
                Process p = new ProcessBuilder("powershell", "-NoProfile", "-Command", script).start();
                p.getOutputStream().write(text.getBytes(StandardCharsets.UTF_8));
                p.getOutputStream().close();
                if (!p.waitFor(20, TimeUnit.SECONDS) || p.exitValue() != 0) {
                    p.destroyForcibly();
                    error.accept("Text-to-speech failed (Windows only).");
                    return;
                }
                play(wav, error);
                Files.deleteIfExists(wav);
            } catch (Exception e) {
                error.accept("Voice failed: " + e.getMessage());
            }
        });
    }

    private void play(Path wav, Consumer<String> error) throws Exception {
        Mixer.Info target = null;
        for (Mixer.Info info : AudioSystem.getMixerInfo()) {
            if (info.getName().contains(device) && !info.getName().startsWith("Port")) target = info;
        }
        if (target == null) {
            error.accept("Audio device '" + device + "' not found. Is VB-CABLE installed?");
            return;
        }
        try (AudioInputStream in = AudioSystem.getAudioInputStream(wav.toFile());
             Clip clip = AudioSystem.getClip(target)) {
            CountDownLatch done = new CountDownLatch(1);
            clip.addLineListener(e -> { if (e.getType() == LineEvent.Type.STOP) done.countDown(); });
            clip.open(in);
            clip.start();
            done.await(60, TimeUnit.SECONDS);
        }
    }
}
