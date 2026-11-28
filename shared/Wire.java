package shared;

import com.google.gson.*;
import java.util.LinkedHashMap;
import java.util.Map;

public final class Wire {
    public static final int ROOM_CHAT_MAX_LENGTH = 367;
    public static final int ROOM_MAX_PLAYERS = 4;
    private static final Gson GSON = new Gson();
    private Wire() {}

    public static String message(String type, Object... fields) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("type", type);
        for (int i = 0; i < fields.length; i += 2)
            values.put((String) fields[i], fields[i + 1]);
        return GSON.toJson(values);
    }

    public static JsonObject parse(String line) {
        return JsonParser.parseString(line).getAsJsonObject();
    }

    public static String string(JsonObject message, String key) {
        var value = message.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Missing or invalid " + key);
        return value.getAsString();
    }
}
