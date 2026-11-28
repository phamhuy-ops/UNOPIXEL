package client;

import com.google.gson.*;
import shared.Wire;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

final class NetworkClient implements AutoCloseable {
    private final Socket socket = new Socket();
    private final BufferedWriter output;

    NetworkClient(String host, int port, Consumer<JsonObject> messages, Runnable disconnected) throws IOException {
        try {
            socket.connect(new InetSocketAddress(host, port), 4000);
            output = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
            Thread reader = new Thread(() -> read(messages, disconnected), "uno-client-reader");
            reader.setDaemon(true);
            reader.start();
        } catch (IOException ex) {
            close();
            throw ex;
        }
    }

    private void read(Consumer<JsonObject> messages, Runnable disconnected) {
        try (var input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = input.readLine()) != null) messages.accept(Wire.parse(line));
        } catch (IOException | RuntimeException ignored) {
            // The UI reports the connection loss.
        } finally {
            close();
            disconnected.run();
        }
    }

    synchronized void send(String type, Object... fields) throws IOException {
        output.write(Wire.message(type, fields));
        output.newLine();
        output.flush();
    }

    @Override public void close() {
        try { socket.close(); } catch (IOException ignored) { }
    }
}
