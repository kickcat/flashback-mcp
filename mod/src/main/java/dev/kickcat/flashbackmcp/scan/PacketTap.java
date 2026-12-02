package dev.kickcat.flashbackmcp.scan;

import com.moulberry.flashback.playback.ReplayPlayer;
import com.moulberry.flashback.playback.ReplayServer;
import dev.kickcat.flashbackmcp.common.scan.ReplayEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Turns replay packets into {@link ReplayEvent}s while a scan is running. Called from the replay
 * server thread (see MixinReplayServer) just before each game packet is applied.
 */
public final class PacketTap {

    private static volatile boolean active = false;
    private static volatile int rangeStart;
    private static volatile int rangeEnd;
    private static final ConcurrentLinkedQueue<ReplayEvent> EVENTS = new ConcurrentLinkedQueue<>();
    private static final int MAX_EVENTS = 250_000;
    private static int count;

    /** Interesting sounds and the event type they stand for. */
    private static final Map<String, String> SOUND_EVENTS = Map.of(
        "minecraft:item.totem.use", "totem",
        "minecraft:entity.lightning_bolt.thunder", "lightning",
        "minecraft:entity.player.attack.crit", "crit",
        "minecraft:ui.toast.challenge_complete", "challenge",
        "minecraft:entity.wither.spawn", "boss",
        "minecraft:entity.ender_dragon.death", "boss",
        "minecraft:entity.generic.explode", "explosion"
    );

    private PacketTap() {
    }

    public static void start(int start, int end) {
        EVENTS.clear();
        count = 0;
        rangeStart = start;
        rangeEnd = end;
        active = true;
    }

    public static void stop() {
        active = false;
    }

    public static boolean isActive() {
        return active;
    }

    public static ConcurrentLinkedQueue<ReplayEvent> events() {
        return EVENTS;
    }

    public static void onPacket(ReplayServer server, int tick, Packet<?> packet) {
        if (!active || server.isProcessingSnapshot || tick < rangeStart || tick > rangeEnd || count >= MAX_EVENTS) {
            return;
        }
        try {
            ReplayEvent event = toEvent(server, tick, packet);
            if (event != null) {
                EVENTS.add(event);
                count++;
            }
        } catch (Throwable ignored) {
            // A packet we cannot interpret must never break playback.
        }
    }

    private static ReplayEvent toEvent(ReplayServer server, int tick, Packet<?> packet) {
        if (packet instanceof ClientboundDamageEventPacket damage) {
            Entity victim = entity(server, damage.entityId());
            // The record holds the real entity id, or -1 when there is no attacker.
            Entity cause = entity(server, damage.sourceCauseId());
            String type = victim instanceof Player ? "player_damage" : "damage";
            return at(tick, type, name(cause), name(victim), victim == null ? null : victim.position(), key(damage.sourceType()));
        }
        if (packet instanceof ClientboundEntityEventPacket entityEvent) {
            byte id = entityEvent.getEventId();
            if (id != 3 && id != 35) {
                return null;
            }
            Entity entity = null;
            for (ServerLevel level : server.getAllLevels()) {
                entity = entityEvent.getEntity(level);
                if (entity != null) {
                    break;
                }
            }
            if (entity == null || entity instanceof ReplayPlayer) {
                return null;
            }
            if (id == 35) {
                return at(tick, "totem", null, name(entity), entity.position(), "totem of undying");
            }
            if (!(entity instanceof LivingEntity)) {
                return null;
            }
            return at(tick, entity instanceof Player ? "player_death" : "death", null, name(entity), entity.position(), typeName(entity));
        }
        if (packet instanceof ClientboundPlayerCombatKillPacket kill) {
            Entity victim = entity(server, kill.playerId());
            return at(tick, "player_death", null, name(victim), victim == null ? null : victim.position(), kill.message().getString());
        }
        if (packet instanceof ClientboundExplodePacket explode) {
            return at(tick, "explosion", null, null, explode.center(), "radius " + explode.radius());
        }
        if (packet instanceof ClientboundSoundPacket sound) {
            String type = SOUND_EVENTS.get(soundKey(sound.getSound()));
            return type == null ? null : at(tick, type, null, null, new Vec3(sound.getX(), sound.getY(), sound.getZ()), soundKey(sound.getSound()));
        }
        if (packet instanceof ClientboundSoundEntityPacket sound) {
            String type = SOUND_EVENTS.get(soundKey(sound.getSound()));
            if (type == null) {
                return null;
            }
            Entity entity = entity(server, sound.getId());
            return at(tick, type, name(entity), null, entity == null ? null : entity.position(), soundKey(sound.getSound()));
        }
        if (packet instanceof ClientboundSystemChatPacket chat) {
            if (chat.overlay()) {
                return null;
            }
            return chatEvent(tick, chat.content());
        }
        if (packet instanceof ClientboundSetTitleTextPacket title) {
            return ReplayEvent.of(tick, "title", null, null, title.text().getString());
        }
        if (packet instanceof ClientboundLevelEventPacket levelEvent && levelEvent.getType() == 2001) {
            BlockPos pos = levelEvent.getPos();
            return new ReplayEvent(tick, "block_break", null, null, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, null);
        }
        return null;
    }

    private static ReplayEvent chatEvent(int tick, Component content) {
        String text = content.getString();
        if (content.getContents() instanceof TranslatableContents translatable) {
            String key = translatable.getKey();
            Object[] args = translatable.getArgs();
            String first = args.length > 0 ? argText(args[0]) : null;
            String second = args.length > 1 ? argText(args[1]) : null;
            if (key.startsWith("chat.type.advancement.challenge")) {
                return ReplayEvent.of(tick, "challenge", first, null, text);
            }
            if (key.startsWith("chat.type.advancement")) {
                return ReplayEvent.of(tick, "advancement", first, null, text);
            }
            if (key.startsWith("death.")) {
                // death.attack.player: "<victim> was slain by <killer>"
                return ReplayEvent.of(tick, "kill_message", second, first, text);
            }
        }
        return ReplayEvent.of(tick, "chat", null, null, text.length() > 200 ? text.substring(0, 200) : text);
    }

    private static String argText(Object arg) {
        return arg instanceof Component component ? component.getString() : String.valueOf(arg);
    }

    private static Entity entity(ReplayServer server, int id) {
        if (id < 0) {
            return null;
        }
        for (ServerLevel level : server.getAllLevels()) {
            Entity entity = level.getEntity(id);
            if (entity != null) {
                return entity;
            }
        }
        return null;
    }

    static String name(Entity entity) {
        if (entity == null) {
            return null;
        }
        if (entity instanceof Player) {
            return entity.getName().getString();
        }
        return typeName(entity);
    }

    private static String typeName(Entity entity) {
        return net.minecraft.world.entity.EntityType.getKey(entity.getType()).getPath();
    }

    private static String key(Holder<?> holder) {
        return holder.unwrapKey().map(k -> k.identifier().getPath()).orElse("unknown");
    }

    private static String soundKey(Holder<SoundEvent> holder) {
        return holder.unwrapKey().map(k -> k.identifier().toString()).orElseGet(() -> holder.value().location().toString());
    }

    private static ReplayEvent at(int tick, String type, String actor, String target, Vec3 pos, String detail) {
        if (pos == null) {
            return ReplayEvent.of(tick, type, actor, target, detail);
        }
        return new ReplayEvent(tick, type, actor, target, pos.x, pos.y, pos.z, detail);
    }
}
