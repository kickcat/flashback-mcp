package dev.kickcat.flashbackmcp.tool.impl;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.kickcat.flashbackmcp.mixin.AccessorTextDisplay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;
import java.util.Map;

/** Small JSON helpers for tool output. */
public final class Json {

    private Json() {
    }

    public static JsonArray vec(Vec3 v) {
        return vec(v.x, v.y, v.z);
    }

    public static JsonArray vec(double x, double y, double z) {
        JsonArray array = new JsonArray();
        array.add(round(x));
        array.add(round(y));
        array.add(round(z));
        return array;
    }

    public static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }

    /** Basic facts plus motion and size (for lists). */
    public static JsonObject entity(Entity entity, Vec3 from) {
        JsonObject json = new JsonObject();
        json.addProperty("uuid", entity.getUUID().toString());
        json.addProperty("name", entity.getName().getString());
        json.addProperty("type", net.minecraft.world.entity.EntityType.getKey(entity.getType()).toString());
        json.addProperty("isPlayer", entity instanceof Player);
        json.add("position", vec(entity.position()));
        json.addProperty("yaw", round(entity.getYRot()));
        json.addProperty("pitch", round(entity.getXRot()));
        // Motion from the last tick's movement (works for other players too, unlike the velocity field).
        double vx = (entity.getX() - entity.xo) * 20;
        double vy = (entity.getY() - entity.yo) * 20;
        double vz = (entity.getZ() - entity.zo) * 20;
        json.addProperty("speed", round(Math.hypot(vx, vz)));
        if (Math.abs(vy) > 0.05) {
            json.addProperty("verticalSpeed", round(vy));
        }
        json.addProperty("width", round(entity.getBbWidth()));
        json.addProperty("height", round(entity.getBbHeight()));
        String state = motionState(entity);
        if (!state.isEmpty()) {
            json.addProperty("state", state);
        }
        if (entity instanceof LivingEntity living) {
            json.addProperty("health", round(living.getHealth()));
            json.addProperty("maxHealth", round(living.getMaxHealth()));
        }
        if (entity.getCustomName() != null) {
            json.addProperty("customName", entity.getCustomName().getString());
        }
        if (from != null) {
            json.addProperty("distance", round(entity.position().distanceTo(from)));
        }
        return json;
    }

    /** Everything we can read about one entity. */
    public static JsonObject entityDetail(Entity entity, Vec3 from) {
        JsonObject json = entity(entity, from);
        json.add("velocity", vec((entity.getX() - entity.xo) * 20, (entity.getY() - entity.yo) * 20, (entity.getZ() - entity.zo) * 20));
        json.addProperty("velocityUnit", "blocks per second, from the last tick's movement");
        json.addProperty("eyeHeight", round(entity.getEyeHeight()));
        json.addProperty("pose", entity.getPose().name().toLowerCase(Locale.ROOT));
        json.addProperty("onGround", entity.onGround());
        json.addProperty("dimension", entity.level().dimension().identifier().toString());
        if (entity.isInvisible()) {
            json.addProperty("invisible", true);
        }
        if (entity.isCurrentlyGlowing()) {
            json.addProperty("glowing", true);
        }
        if (entity.isOnFire()) {
            json.addProperty("onFire", true);
        }
        if (entity.getVehicle() != null) {
            json.addProperty("riding", net.minecraft.world.entity.EntityType.getKey(entity.getVehicle().getType()).toString());
        }
        if (!entity.getPassengers().isEmpty()) {
            json.addProperty("passengers", entity.getPassengers().size());
        }
        if (entity.getCustomName() != null) {
            json.addProperty("customNameVisible", entity.isCustomNameVisible());
        }
        if (entity instanceof Display.TextDisplay text) {
            json.addProperty("text", ((AccessorTextDisplay) text).fmcp$getText().getString());
        }
        if (entity instanceof LivingEntity living) {
            json.addProperty("scale", round(living.getScale()));
            JsonObject attributes = new JsonObject();
            for (Map.Entry<String, Holder<Attribute>> e : Map.of(
                "movement_speed", Attributes.MOVEMENT_SPEED, "scale", Attributes.SCALE, "step_height", Attributes.STEP_HEIGHT,
                "jump_strength", Attributes.JUMP_STRENGTH, "gravity", Attributes.GRAVITY, "flying_speed", Attributes.FLYING_SPEED).entrySet()) {
                if (living.getAttributes().hasAttribute(e.getValue())) {
                    attributes.addProperty(e.getKey(), Math.round(living.getAttributeValue(e.getValue()) * 10000) / 10000.0);
                }
            }
            json.add("attributes", attributes);
            JsonArray effects = new JsonArray();
            for (MobEffectInstance effect : living.getActiveEffects()) {
                JsonObject o = new JsonObject();
                o.addProperty("effect", effect.getEffect().getRegisteredName());
                o.addProperty("level", effect.getAmplifier() + 1);
                o.addProperty("seconds", effect.getDuration() < 0 ? -1 : effect.getDuration() / 20);
                effects.add(o);
            }
            if (!effects.isEmpty()) {
                json.add("effects", effects);
            }
            JsonObject equipment = new JsonObject();
            for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND, EquipmentSlot.HEAD,
                EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                ItemStack stack = living.getItemBySlot(slot);
                if (!stack.isEmpty()) {
                    String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
                    equipment.addProperty(slot.name().toLowerCase(Locale.ROOT), id + (stack.getCount() > 1 ? " x" + stack.getCount() : "")
                        + " (" + stack.getHoverName().getString() + ")");
                }
            }
            if (!equipment.isEmpty()) {
                json.add("equipment", equipment);
            }
        }
        if (entity instanceof Player player) {
            ClientPacketListener connection = Minecraft.getInstance().getConnection();
            PlayerInfo info = connection == null ? null : connection.getPlayerInfo(player.getUUID());
            json.addProperty("inTabList", info != null);
            if (info == null) {
                json.addProperty("note", "not in the tab list: probably a server NPC");
            } else {
                json.addProperty("gameMode", info.getGameMode().getName());
                json.addProperty("pingMs", info.getLatency());
            }
        }
        return json;
    }

    static String motionState(Entity entity) {
        StringBuilder sb = new StringBuilder();
        if (entity.isSprinting()) {
            sb.append("sprinting ");
        }
        if (entity.isCrouching()) {
            sb.append("sneaking ");
        }
        if (entity.isSwimming()) {
            sb.append("swimming ");
        }
        if (entity instanceof LivingEntity living) {
            if (living.isFallFlying()) {
                sb.append("gliding ");
            }
            if (living.isBlocking()) {
                sb.append("blocking ");
            } else if (living.isUsingItem()) {
                sb.append("using-item ");
            }
        }
        if (entity instanceof Player p && p.getAbilities().flying) {
            sb.append("flying ");
        }
        if (!entity.onGround() && !(entity instanceof Player p && p.getAbilities().flying) && Math.abs(entity.getY() - entity.yo) > 0.01) {
            sb.append("airborne ");
        }
        return sb.toString().trim();
    }
}
