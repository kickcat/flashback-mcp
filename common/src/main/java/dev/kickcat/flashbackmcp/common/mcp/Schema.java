package dev.kickcat.flashbackmcp.common.mcp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Small fluent builder for JSON Schema objects used as MCP tool inputSchema. */
public final class Schema {

    private final JsonObject properties = new JsonObject();
    private final JsonArray required = new JsonArray();

    public static Schema object() {
        return new Schema();
    }

    public Schema integer(String name, String description) {
        return prop(name, "integer", description);
    }

    public Schema number(String name, String description) {
        return prop(name, "number", description);
    }

    public Schema string(String name, String description) {
        return prop(name, "string", description);
    }

    public Schema bool(String name, String description) {
        return prop(name, "boolean", description);
    }

    public Schema enumString(String name, String description, String... values) {
        JsonObject prop = new JsonObject();
        prop.addProperty("type", "string");
        prop.addProperty("description", description);
        JsonArray array = new JsonArray();
        for (String value : values) {
            array.add(value);
        }
        prop.add("enum", array);
        this.properties.add(name, prop);
        return this;
    }

    /** A free-form object (additional properties allowed). */
    public Schema anyObject(String name, String description) {
        return prop(name, "object", description);
    }

    public Schema numberArray(String name, String description) {
        return array(name, description, typeOnly("number"));
    }

    public Schema stringArray(String name, String description) {
        return array(name, description, typeOnly("string"));
    }

    public Schema integerArray(String name, String description) {
        return array(name, description, typeOnly("integer"));
    }

    public Schema objectArray(String name, String description) {
        return array(name, description, typeOnly("object"));
    }

    public Schema array(String name, String description, JsonElement items) {
        JsonObject prop = new JsonObject();
        prop.addProperty("type", "array");
        prop.addProperty("description", description);
        prop.add("items", items);
        this.properties.add(name, prop);
        return this;
    }

    public Schema required(String... names) {
        for (String name : names) {
            this.required.add(name);
        }
        return this;
    }

    public JsonObject build() {
        JsonObject schema = new JsonObject();
        schema.addProperty("type", "object");
        schema.add("properties", this.properties);
        if (!this.required.isEmpty()) {
            schema.add("required", this.required);
        }
        return schema;
    }

    private Schema prop(String name, String type, String description) {
        JsonObject prop = new JsonObject();
        prop.addProperty("type", type);
        prop.addProperty("description", description);
        this.properties.add(name, prop);
        return this;
    }

    private static JsonObject typeOnly(String type) {
        JsonObject object = new JsonObject();
        object.addProperty("type", type);
        return object;
    }
}
