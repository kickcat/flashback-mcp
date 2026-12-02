package dev.kickcat.flashbackmcp.tool.impl;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.moulberry.flashback.combo_options.GlowingOverride;
import com.moulberry.flashback.state.EditorState;
import com.moulberry.flashback.visuals.ReplayVisuals;
import dev.kickcat.flashbackmcp.common.mcp.Schema;
import dev.kickcat.flashbackmcp.common.mcp.ToolResults;
import dev.kickcat.flashbackmcp.flashback.FB;
import dev.kickcat.flashbackmcp.tool.Args;
import dev.kickcat.flashbackmcp.tool.ToolException;
import dev.kickcat.flashbackmcp.tool.ToolRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/** Flashback visuals, per-player options, render filters, game options and Iris shaders. */
public final class VisualTools {

    private static final Gson GSON = new GsonBuilder().serializeSpecialFloatingPointValues().create();

    private VisualTools() {
    }

    public static void register(ToolRegistry r) {
        r.registerQuiet("get_visuals",
            "Flashback's Visuals panel for this replay: HUD elements (chat, hotbar, scoreboard...), what renders (blocks, entities, particles, sky, nametags), fog, FOV/roll override, weather, time of day, night vision, guides, aspect ratio.",
            Schema.object().build(), a -> ToolResults.json(GSON.toJsonTree(FB.editor().replayVisuals).getAsJsonObject()));

        r.register("set_visuals",
            "Changes Flashback Visuals fields (merge: only the fields given change). Field names as in get_visuals, e.g. {\"showHotbar\": false, \"renderParticles\": false, \"overrideWeatherMode\": \"CLEAR\", \"overrideTimeOfDay\": 6000, \"overrideFov\": true, \"overrideFovAmount\": 50}. These apply to the whole replay and are saved with it.",
            Schema.object().anyObject("changes", "Field -> new value").required("changes").build(),
            VisualTools::setVisuals);

        r.register("set_player_options",
            "Per-player options from Flashback's Player List: hide during export, hide nametag, glowing (default/force_glow/force_no_glow), name override, mute voice, hide cape. Also audio_source: whose position the export hears from.",
            Schema.object()
                .string("player", "Player name or UUID").required("player")
                .bool("hide_during_export", "Hide this player in exports")
                .bool("hide_nametag", "Hide their nametag")
                .enumString("glowing", "Glowing outline", "default", "force_glow", "force_no_glow")
                .string("name_override", "Display a different name (empty string clears)")
                .bool("mute_voice", "Mute their voice chat (Simple Voice Chat)")
                .bool("hide_cape", "Hide their cape")
                .bool("audio_source", "true = export audio is heard from this player; false = clear")
                .build(),
            VisualTools::setPlayerOptions);

        r.register("set_filters",
            "Render filters (Flashback's Render Filter window): hide entity types or particle types, e.g. entities ['minecraft:item', 'minecraft:experience_orb'], particles ['minecraft:smoke']. mode add/remove/set.",
            Schema.object()
                .stringArray("entities", "Entity type ids")
                .stringArray("particles", "Particle type ids")
                .enumString("mode", "add (hide these), remove (show again), set (replace the list)", "add", "remove", "set")
                .bool("hide_all_spectators", "Hide players in spectator mode")
                .build(),
            VisualTools::setFilters);

        r.registerQuiet("get_game_options",
            "Minecraft video/game options with current values (render distance, particles, graphics preset, clouds, entity shadows, fov, gamma, bobView...). Pass names to read only some.",
            Schema.object().stringArray("names", "Option names (default: all)").build(),
            a -> ToolResults.json(gameOptions(a.has("names") ? Set.copyOf(a.stringList("names")) : null)));

        r.register("set_game_options",
            "Sets Minecraft options by name, e.g. {\"particles\": \"MINIMAL\", \"renderDistance\": 16, \"entityShadows\": false, \"bobView\": false, \"cloudStatus\": \"OFF\"}. Enum values are case-insensitive. Saved to options.txt.",
            Schema.object().anyObject("changes", "Option name -> value").required("changes").build(),
            VisualTools::setGameOptions);

        r.register("shaders",
            "Iris shaders: action status (current pack, enabled, available packs), enable, disable, or select a pack by file name (also enables).",
            Schema.object()
                .enumString("action", "What to do", "status", "enable", "disable", "select")
                .string("pack", "Shader pack file/folder name for select")
                .required("action").build(),
            VisualTools::shaders);
    }

    // ------------------------------------------------------------------ visuals

    private static JsonObject setVisuals(Args a) {
        EditorState editor = FB.editor();
        ReplayVisuals visuals = editor.replayVisuals;
        JsonObject current = GSON.toJsonTree(visuals).getAsJsonObject();
        JsonObject changes = a.object("changes");
        List<String> unknown = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry : changes.entrySet()) {
            if (!current.has(entry.getKey())) {
                unknown.add(entry.getKey());
                continue;
            }
            current.add(entry.getKey(), entry.getValue());
        }
        if (!unknown.isEmpty()) {
            throw new ToolException("Unknown visuals fields " + unknown + ". Valid: " + current.keySet());
        }
        ReplayVisuals parsed;
        try {
            parsed = GSON.fromJson(current, ReplayVisuals.class);
        } catch (Exception e) {
            throw new ToolException("Bad value: " + e.getMessage());
        }
        // Copy field by field: replayVisuals is final in EditorState.
        for (Field field : ReplayVisuals.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || Modifier.isTransient(field.getModifiers())) {
                continue;
            }
            try {
                field.setAccessible(true);
                field.set(visuals, field.get(parsed));
            } catch (IllegalAccessException e) {
                throw new ToolException("Could not set " + field.getName());
            }
        }
        editor.markDirty();
        return ToolResults.text("Visuals updated: " + changes.keySet());
    }

    private static JsonObject setPlayerOptions(Args a) {
        EditorState editor = FB.editor();
        UUID uuid = EditTools.resolveUuid(a.string("player"));
        List<String> changed = new ArrayList<>();
        if (a.has("hide_during_export")) {
            toggle(editor.hideDuringExport, uuid, a.bool("hide_during_export", false));
            changed.add("hide_during_export");
        }
        if (a.has("hide_nametag")) {
            toggle(editor.hideNametags, uuid, a.bool("hide_nametag", false));
            changed.add("hide_nametag");
        }
        if (a.has("mute_voice")) {
            toggle(editor.muteVoice, uuid, a.bool("mute_voice", false));
            changed.add("mute_voice");
        }
        if (a.has("hide_cape")) {
            toggle(editor.hideCape, uuid, a.bool("hide_cape", false));
            changed.add("hide_cape");
        }
        if (a.has("glowing")) {
            GlowingOverride glow = GlowingOverride.valueOf(a.string("glowing").toUpperCase(Locale.ROOT));
            if (glow == GlowingOverride.DEFAULT) {
                editor.glowingOverride.remove(uuid);
            } else {
                editor.glowingOverride.put(uuid, glow);
            }
            changed.add("glowing");
        }
        if (a.has("name_override")) {
            String name = a.string("name_override");
            if (name.isEmpty()) {
                editor.nameOverride.remove(uuid);
            } else {
                editor.nameOverride.put(uuid, name);
            }
            changed.add("name_override");
        }
        if (a.has("audio_source")) {
            editor.audioSourceEntity = a.bool("audio_source", false) ? uuid : null;
            changed.add("audio_source");
        }
        editor.markDirty();
        return ToolResults.text("Updated " + changed + " for " + uuid);
    }

    private static void toggle(Set<UUID> set, UUID uuid, boolean on) {
        if (on) {
            set.add(uuid);
        } else {
            set.remove(uuid);
        }
    }

    private static JsonObject setFilters(Args a) {
        EditorState editor = FB.editor();
        String mode = a.string("mode", "add");
        if (a.has("entities")) {
            apply(editor.filteredEntities, a.stringList("entities"), mode);
        }
        if (a.has("particles")) {
            apply(editor.filteredParticles, a.stringList("particles"), mode);
        }
        if (a.has("hide_all_spectators")) {
            editor.hideAllSpectators = a.bool("hide_all_spectators", false);
        }
        editor.markDirty();
        JsonObject json = new JsonObject();
        JsonArray entities = new JsonArray();
        editor.filteredEntities.forEach(entities::add);
        JsonArray particles = new JsonArray();
        editor.filteredParticles.forEach(particles::add);
        json.add("hiddenEntities", entities);
        json.add("hiddenParticles", particles);
        json.addProperty("hideAllSpectators", editor.hideAllSpectators);
        return ToolResults.json(json);
    }

    private static void apply(Set<String> set, List<String> ids, String mode) {
        List<String> normalized = ids.stream().map(id -> id.contains(":") ? id : "minecraft:" + id).toList();
        switch (mode) {
            case "remove" -> normalized.forEach(set::remove);
            case "set" -> {
                set.clear();
                set.addAll(normalized);
            }
            default -> set.addAll(normalized);
        }
    }

    // ------------------------------------------------------------------ game options

    private static Map<String, OptionInstance<?>> optionInstances() {
        Options options = Minecraft.getInstance().options;
        Map<String, OptionInstance<?>> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Field field : Options.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || !OptionInstance.class.isAssignableFrom(field.getType())) {
                continue;
            }
            try {
                field.setAccessible(true);
                OptionInstance<?> option = (OptionInstance<?>) field.get(options);
                if (option != null) {
                    map.put(field.getName(), option);
                }
            } catch (Throwable ignored) {
            }
        }
        return map;
    }

    private static JsonObject gameOptions(Set<String> names) {
        JsonObject json = new JsonObject();
        for (Map.Entry<String, OptionInstance<?>> entry : optionInstances().entrySet()) {
            if (names != null && names.stream().noneMatch(n -> n.equalsIgnoreCase(entry.getKey()))) {
                continue;
            }
            Object value = entry.getValue().get();
            if (value instanceof Enum<?> e) {
                JsonObject ej = new JsonObject();
                ej.addProperty("value", e.name());
                JsonArray choices = new JsonArray();
                for (Object c : e.getDeclaringClass().getEnumConstants()) {
                    choices.add(((Enum<?>) c).name());
                }
                ej.add("choices", choices);
                json.add(entry.getKey(), ej);
            } else if (value instanceof Number n) {
                json.addProperty(entry.getKey(), n);
            } else if (value instanceof Boolean b) {
                json.addProperty(entry.getKey(), b);
            } else if (value != null) {
                json.addProperty(entry.getKey(), value.toString());
            }
        }
        return json;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static JsonObject setGameOptions(Args a) {
        Map<String, OptionInstance<?>> options = optionInstances();
        JsonObject changes = a.object("changes");
        List<String> done = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry : changes.entrySet()) {
            OptionInstance option = options.get(entry.getKey());
            if (option == null) {
                errors.add(entry.getKey() + ": unknown option");
                continue;
            }
            if (entry.getKey().equalsIgnoreCase("fullscreen")) {
                errors.add("fullscreen: not allowed (captures need windowed mode)");
                continue;
            }
            Object current = option.get();
            try {
                Object value;
                JsonElement v = entry.getValue();
                if (current instanceof Boolean) {
                    value = v.getAsBoolean();
                } else if (current instanceof Integer) {
                    value = v.getAsInt();
                } else if (current instanceof Double) {
                    value = v.getAsDouble();
                } else if (current instanceof Float) {
                    value = v.getAsFloat();
                } else if (current instanceof Enum<?> e) {
                    value = Enum.valueOf((Class) e.getDeclaringClass(), v.getAsString().toUpperCase(Locale.ROOT));
                } else {
                    errors.add(entry.getKey() + ": unsupported type " + current.getClass().getSimpleName());
                    continue;
                }
                option.set(value);
                Object after = option.get();
                done.add(entry.getKey() + " = " + after + (after.equals(value) ? "" : " (clamped)"));
            } catch (Exception e) {
                errors.add(entry.getKey() + ": " + e.getMessage());
            }
        }
        Minecraft.getInstance().options.save();
        // OptionInstance callbacks already reload chunks for options that need it.
        JsonObject json = new JsonObject();
        JsonArray changed = new JsonArray();
        done.forEach(changed::add);
        json.add("changed", changed);
        if (!errors.isEmpty()) {
            JsonArray err = new JsonArray();
            errors.forEach(err::add);
            json.add("errors", err);
        }
        return ToolResults.json(json);
    }

    // ------------------------------------------------------------------ shaders (Iris via reflection)

    private static JsonObject shaders(Args a) {
        Class<?> iris;
        try {
            iris = Class.forName("net.irisshaders.iris.Iris");
        } catch (ClassNotFoundException e) {
            throw new ToolException("Iris is not installed");
        }
        try {
            Object config = iris.getMethod("getIrisConfig").invoke(null);
            String action = a.string("action");
            switch (action) {
                case "enable", "disable" -> {
                    boolean enable = action.equals("enable");
                    Object api = Class.forName("net.irisshaders.iris.api.v0.IrisApi").getMethod("getInstance").invoke(null);
                    Object apiConfig = api.getClass().getMethod("getConfig").invoke(api);
                    Method setter = apiConfig.getClass().getMethod("setShadersEnabledAndApply", boolean.class);
                    setter.setAccessible(true);
                    setter.invoke(apiConfig, enable);
                }
                case "select" -> {
                    String pack = a.string("pack");
                    java.nio.file.Path dir = (java.nio.file.Path) iris.getMethod("getShaderpacksDirectory").invoke(null);
                    if (!java.nio.file.Files.exists(dir.resolve(pack))) {
                        throw new ToolException("No shader pack '" + pack + "' in " + dir + ". Use action status to list packs.");
                    }
                    config.getClass().getMethod("setShaderPackName", String.class).invoke(config, pack);
                    config.getClass().getMethod("setShadersEnabled", boolean.class).invoke(config, true);
                    config.getClass().getMethod("save").invoke(config);
                    iris.getMethod("reload").invoke(null);
                }
                case "status" -> {
                }
                default -> throw new ToolException("Unknown action " + action);
            }
            JsonObject json = new JsonObject();
            json.addProperty("enabled", (Boolean) config.getClass().getMethod("areShadersEnabled").invoke(config));
            Object name = config.getClass().getMethod("getShaderPackName").invoke(config);
            json.addProperty("pack", name instanceof java.util.Optional<?> o ? (String) o.orElse(null) : null);
            java.nio.file.Path dir = (java.nio.file.Path) iris.getMethod("getShaderpacksDirectory").invoke(null);
            JsonArray packs = new JsonArray();
            if (java.nio.file.Files.isDirectory(dir)) {
                try (var stream = java.nio.file.Files.list(dir)) {
                    stream.map(p -> p.getFileName().toString())
                        .filter(n -> n.endsWith(".zip") || java.nio.file.Files.isDirectory(dir.resolve(n)))
                        .sorted().forEach(packs::add);
                }
            }
            json.add("availablePacks", packs);
            return ToolResults.json(json);
        } catch (ToolException e) {
            throw e;
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw new ToolException("Iris failed: " + e.getCause());
        } catch (Exception e) {
            throw new ToolException("Iris API not compatible: " + e);
        }
    }
}
