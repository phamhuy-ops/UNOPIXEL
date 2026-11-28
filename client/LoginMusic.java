package client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutionException;
import java.util.prefs.Preferences;
import javax.sound.sampled.*;
import javax.swing.SwingWorker;

final class LoginMusic {
    private final Preferences preferences = Preferences.userNodeForPackage(LoginMusic.class);
    private final Path file;
    private Clip clip;
    private boolean loading;
    private boolean playbackRequested;
    private boolean visible;
    private boolean muted;
    private boolean pauseWhenInactive;
    private boolean windowActive = true;
    private int volume;

    LoginMusic(Path assets) {
        Path loop = assets.resolve("audio/login-lobby-loop.wav");
        file = Files.isRegularFile(loop) ? loop : assets.resolve("audio/login-loop.wav");
        muted = preferences.getBoolean("loginMusicMuted", false);
        pauseWhenInactive = preferences.getBoolean("loginPauseMusicWhenInactive", true);
        volume = Math.max(0, Math.min(100, preferences.getInt("loginMusicVolume", 35)));
    }

    int volume() { return volume; }
    boolean muted() { return muted; }
    boolean pauseWhenInactive() { return pauseWhenInactive; }

    void setPauseWhenInactive(boolean value) {
        pauseWhenInactive = value;
        preferences.putBoolean("loginPauseMusicWhenInactive", value);
        update();
    }

    void setWindowActive(boolean value) {
        if (windowActive == value) return;
        windowActive = value;
        update();
    }

    void setVolume(int value) {
        preferences.putInt("loginMusicVolume", value);
        previewVolume(value);
    }

    void previewVolume(int value) {
        volume = value;
        update();
    }

    void setMuted(boolean value) {
        muted = value;
        preferences.putBoolean("loginMusicMuted", value);
        update();
    }

    void setVisible(boolean value) {
        visible = value;
        update();
    }

    private void update() {
        boolean play = visible && !muted && volume > 0 && (!pauseWhenInactive || windowActive);
        if (clip != null) {
            if (clip.isControlSupported(FloatControl.Type.MASTER_GAIN) && volume > 0) {
                var gain = (FloatControl) clip.getControl(FloatControl.Type.MASTER_GAIN);
                float decibels = (float) (20.0 * Math.log10(volume / 100.0));
                gain.setValue(Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), decibels)));
            }
            if (play != playbackRequested) {
                playbackRequested = play;
                if (play) clip.loop(Clip.LOOP_CONTINUOUSLY);
                else clip.stop();
            }
        } else if (play && !loading) {
            load();
        }
    }

    private void load() {
        loading = true;
        new SwingWorker<Clip, Void>() {
            @Override protected Clip doInBackground() throws IOException, UnsupportedAudioFileException, LineUnavailableException {
                try (var stream = AudioSystem.getAudioInputStream(file.toFile())) {
                    Clip opened = AudioSystem.getClip();
                    try {
                        opened.open(stream);
                        return opened;
                    } catch (IOException | LineUnavailableException | RuntimeException ex) {
                        opened.close();
                        throw ex;
                    }
                }
            }

            @Override protected void done() {
                loading = false;
                try {
                    clip = get();
                    update();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException ex) {
                    System.err.println("Login music unavailable: " + ex.getCause().getMessage());
                }
            }
        }.execute();
    }
}
