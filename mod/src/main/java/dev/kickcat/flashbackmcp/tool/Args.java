package dev.kickcat.flashbackmcp.tool;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/** Typed access to tool arguments with readable errors. */
public final class Args {

    private final JsonObject json;

    public Args(JsonObject json) {
        this.json = json == null ? new JsonObject() : json;
    }

    public JsonObject raw() {
        return this.json;
    }

    public boolean has(String name) {
        return this.json.has(name) && !this.json.get(name).isJsonNull();
    }

    /** True if the key is present, even with an explicit null (used to clear values). */
    public boolean present(String name) {
        return this.json.has(name);
    }

    public int intValue(String name) {
        return require(name).getAsInt();
    }

    public int intValue(String name, int fallback) {
        return has(name) ? this.json.get(name).getAsInt() : fallback;
    }

    public Integer optInt(String name) {
        return has(name) ? this.json.get(name).getAsInt() : null;
    }

    public double doubleValue(String name) {
        return require(name).getAsDouble();
    }

    public double doubleValue(String name, double fallback) {
        return has(name) ? this.json.get(name).getAsDouble() : fallback;
    }

    public Double optDouble(String name) {
        return has(name) ? this.json.get(name).getAsDouble() : null;
    }

    public boolean bool(String name, boolean fallback) {
        return has(name) ? this.json.get(name).getAsBoolean() : fallback;
    }

    public Boolean optBool(String name) {
        return has(name) ? this.json.get(name).getAsBoolean() : null;
    }

    public String string(String name) {
        return require(name).getAsString();
    }

    public String string(String name, String fallback) {
        return has(name) ? this.json.get(name).getAsString() : fallback;
    }

    public JsonObject object(String name) {
        JsonElement element = require(name);
        if (!element.isJsonObject()) {
            throw new ToolException("'" + name + "' must be an object");
        }
        return element.getAsJsonObject();
    }

    public JsonArray array(String name) {
        JsonElement element = require(name);
        if (!element.isJsonArray()) {
            throw new ToolException("'" + name + "' must be an array");
        }
        return element.getAsJsonArray();
    }

    public List<String> stringList(String name) {
        List<String> list = new ArrayList<>();
        if (has(name)) {
            for (JsonElement element : array(name)) {
                list.add(element.getAsString());
            }
        }
        return list;
    }

    /** Reads [x, y, z] or {x, y, z}. */
    public double[] vec3(String name) {
        JsonElement element = require(name);
        if (element.isJsonArray() && element.getAsJsonArray().size() == 3) {
            JsonArray a = element.getAsJsonArray();
            return new double[]{a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble()};
        }
        if (element.isJsonObject()) {
            JsonObject o = element.getAsJsonObject();
            return new double[]{o.get("x").getAsDouble(), o.get("y").getAsDouble(), o.get("z").getAsDouble()};
        }
        throw new ToolException("'" + name + "' must be [x, y, z]");
    }

    private JsonElement require(String name) {
        if (!has(name)) {
            throw new ToolException("Missing required argument '" + name + "'");
        }
        return this.json.get(name);
    }
}
