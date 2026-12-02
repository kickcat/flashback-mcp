package dev.kickcat.flashbackmcp.tool.impl;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** Small JSON helpers for tool output. */
final class Json {

    private Json() {
    }

    static JsonArray vec(Vec3 v) {
        return vec(v.x, v.y, v.z);
    }

    static JsonArray vec(double x, double y, double z) {
        JsonArray array = new JsonArray();
        array.add(round(x));
        array.add(round(y));
        array.add(round(z));
        return array;
    }

    static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }

    static JsonObject entity(Entity entity, Vec3 from) {
        JsonObject json = new JsonObject();
        json.addProperty("uuid", entity.getUUID().toString());
        json.addProperty("name", entity.getName().getString());
        json.addProperty("type", net.minecraft.world.entity.EntityType.getKey(entity.getType()).toString());
        json.addProperty("isPlayer", entity instanceof Player);
        json.add("position", vec(entity.position()));
        json.addProperty("yaw", round(entity.getYRot()));
        json.addProperty("pitch", round(entity.getXRot()));
        if (entity instanceof LivingEntity living) {
            json.addProperty("health", round(living.getHealth()));
            json.addProperty("maxHealth", round(living.getMaxHealth()));
        }
        if (from != null) {
            json.addProperty("distance", round(entity.position().distanceTo(from)));
        }
        return json;
    }
}
