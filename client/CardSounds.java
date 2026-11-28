package client;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.ExecutionException;
import javax.sound.sampled.*;
import javax.swing.SwingWorker;

final class CardSounds {
    private record Sounds(Clip select, Clip play, Clip draw) {}

    private Sounds sounds;

    CardSounds(Path assets) {
        Path audio = assets.resolve("audio");
        new SwingWorker<Sounds, Void>() {
            @Override protected Sounds doInBackground() {
                return new Sounds(load(audio.resolve("card-select.wav")), load(audio.resolve("card-play.wav")),
                    load(audio.resolve("card-draw.wav")));
            }

            @Override protected void done() {
                try {
                    sounds = get();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException ex) {
                    System.err.println("Card sounds unavailable: " + ex.getCause().getMessage());
                }
            }
        }.execute();
    }

    void select() { if (sounds != null) replay(sounds.select()); }

    void play() { if (sounds != null) replay(sounds.play()); }

    void draw() { if (sounds != null) replay(sounds.draw()); }

    private static Clip load(Path path) {
        Clip clip = null;
        try (var stream = AudioSystem.getAudioInputStream(path.toFile())) {
            clip = AudioSystem.getClip();
            clip.open(stream);
            return clip;
        } catch (IOException | UnsupportedAudioFileException | LineUnavailableException | IllegalArgumentException ex) {
            if (clip != null) clip.close();
            System.err.println("Unable to load " + path.getFileName() + ": " + ex.getMessage());
            return null;
        }
    }

    private static void replay(Clip clip) {
        if (clip == null) return;
        clip.stop();
        clip.setFramePosition(0);
        clip.start();
    }
}
