package ru.wexsense.client.render;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.component.DataComponents;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import ru.wexsense.client.WexSenseClient;
import ru.wexsense.client.config.ConfigStore.RadarCategory;
import ru.wexsense.client.config.ConfigStore.RadarStyle;
import ru.wexsense.client.config.ConfigStore.Settings;

final class HudMarkers {
    static final byte ENTITY = 0, WAYPOINT = 1, DEATH = 2;
    static final int CAPACITY = 768;
    // Half the diagonal of the widest view (176 blocks), plus movement between tick and render.
    private static final int RADAR_LIMIT = 512, COLLECTION_RANGE = 128, MOB_DEPTH_WITHOUT_VISIBILITY_CHECK = 11;
    private static final double SNAP_DISTANCE_SQUARED = 8 * 8;
    private static final Pattern CAPTION_PREFIX = Pattern.compile("^(?:[\\p{Cf}\\h]*[:：·•\\p{Co}])+[\\p{Cf}\\h]+(?=[\\p{L}\\p{N}])");
    private final IdentityHashMap<Entity, EntityMotion> entityMotion = new IdentityHashMap<>();
    private final EntityMotion[] liveSamples = new EntityMotion[CAPACITY];
    private int radarTick;
    private final double[] x = new double[CAPACITY], z = new double[CAPACITY];
    private final double[] fixedY = new double[CAPACITY - RADAR_LIMIT];
    private final String[] fixedNames = new String[CAPACITY - RADAR_LIMIT];
    final byte[] type = new byte[CAPACITY];
    final int[] color = new int[CAPACITY];
    final RadarCategory[] category = new RadarCategory[CAPACITY];
    private final Entity[] entities = new Entity[CAPACITY];
    private final String[] captionTexts = new String[CAPACITY];
    private Language captionLanguage;
    private final EntityIcons icons = new EntityIcons();
    private final ArrayList<Entity> candidates = new ArrayList<>();
    private Player altitudePlayer;
    private double groundY, radarY;
    private boolean hasGround;
    int count, fixedCount;

    void reset() {
        clearMarkers();
        entityMotion.clear();
        altitudePlayer = null;
        hasGround = false;
    }

    private void clearMarkers() {
        Arrays.fill(entities, 0, count, null);
        Arrays.fill(captionTexts, fixedCount, count, null);
        Arrays.fill(category, 0, count, null);
        Arrays.fill(liveSamples, fixedCount, count, null);
        Arrays.fill(fixedNames, 0, fixedCount, null);
        count = fixedCount = 0;
    }

    int iconSize(int index, float scale, RadarStyle style) {
        if (style == null) return Math.max(1, Math.round(16 * scale));
        int base = Math.clamp(Math.round(16 * scale), 10, 22);
        if (category[index] == RadarCategory.ITEMS) base = Math.round(base * 1.25f);
        return Math.max(1, Math.round(base * (style.scale / 100f)));
    }

    double x(int index, float delta) {
        EntityMotion sample = liveSamples[index];
        return sample == null ? x[index] : sample.x(delta);
    }

    double z(int index, float delta) {
        EntityMotion sample = liveSamples[index];
        return sample == null ? z[index] : sample.z(delta);
    }

    String fixedName(int index) {
        return index < fixedCount ? fixedNames[index] : null;
    }

    double distance(int index, Vec3 player) {
        return Math.sqrt(player.distanceToSqr(x[index], fixedY[index], z[index]));
    }

    boolean isVisible(Minecraft client, int index) {
        Entity entity = entities[index];
        return entity == null || canShow(client, entity);
    }

    boolean isPlayerNamed(int index, String name) {
        return entities[index] instanceof Player player && name.equals(player.getGameProfile().name());
    }

    private boolean canShow(Minecraft client, Entity entity) {
        // A crouch hides the vanilla name tag in some situations; it doesn't make the player invisible.
        if (entity == client.player || entity.level() != client.level || !entity.isAlive()
                || entity.isSpectator() || entity instanceof ItemFrame || entity.getType() == EntityTypes.FIREWORK_ROCKET) return false;
        // The effect and the shared invisibility flag can update separately on the client.
        if ((entity.isInvisible() || entity instanceof LivingEntity living && living.hasEffect(MobEffects.INVISIBILITY))
                && !(entity instanceof Player player && wearsArmor(player))) return false;
        // Servers use text displays or invisible/marker armor stands for floating text.
        return entity.getType() != EntityTypes.TEXT_DISPLAY && entity.getType() != EntityTypes.INTERACTION
                && entity.getType() != EntityTypes.AREA_EFFECT_CLOUD && entity.getType() != EntityTypes.MARKER
                && !(entity instanceof ArmorStand stand && stand.isMarker());
    }

    private static boolean wearsArmor(Player player) {
        return player.hasItemInSlot(EquipmentSlot.HEAD) || player.hasItemInSlot(EquipmentSlot.CHEST)
                || player.hasItemInSlot(EquipmentSlot.LEGS) || player.hasItemInSlot(EquipmentSlot.FEET);
    }

    void drawEntityIcon(GuiGraphicsExtractor gui, Minecraft client, int index, float x, float y, int side, int rounding) {
        icons.draw(gui, client, entities[index], x, y, side, category[index].hasPortraitRounding() ? rounding : 0);
    }

    String caption(int index) {
        Language language = Language.getInstance();
        if (language != captionLanguage) {
            Arrays.fill(captionTexts, fixedCount, count, null);
            captionLanguage = language;
        }
        String text = captionTexts[index];
        if (text != null) return text;
        Entity entity = entities[index];
        var name = entity instanceof ItemEntity item ? defaultItemName(item.getItem()) : entity.getName();
        return captionTexts[index] = radarCaption(name.getString(128));
    }

    private static Component defaultItemName(ItemStack stack) {
        if (stack.hasNonDefault(DataComponents.ITEM_NAME)) {
            // Keep data used for names such as potion effects while discarding per-stack name overrides.
            stack = stack.copy();
            stack.copyFrom(DataComponents.ITEM_NAME, stack.getPrototype());
        }
        return stack.getItemName();
    }

    static String radarCaption(String text) {
        return CAPTION_PREFIX.matcher(plainCaption(text)).replaceFirst("");
    }

    static String plainCaption(String text) {
        return ChatFormatting.stripFormatting(text.replace("§x", "").replace("§X", ""))
                .replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').strip();
    }

    private static RadarCategory classify(Entity entity) {
        if (entity instanceof Player) return RadarCategory.PLAYERS;
        if (entity instanceof ItemEntity) return RadarCategory.ITEMS;
        if (entity instanceof Mob) {
            return entity instanceof Enemy || entity.getType().getCategory() == MobCategory.MONSTER
                    ? RadarCategory.HOSTILE : RadarCategory.PEACEFUL;
        }
        return RadarCategory.OTHER;
    }

    void collect(Minecraft client, Settings settings, boolean worldMapRadar) {
        clearMarkers();
        if (!settings.enabled && !worldMapRadar) {
            entityMotion.clear();
            altitudePlayer = null;
            hasGround = false;
            return;
        }
        updateAltitude(client.player);
        String world = WexSenseClient.worldScope(), dimension = WexSenseClient.dimension();
        double px = client.player.getX(), pz = client.player.getZ();
        if (settings.markerOpacity > 0 && settings.showDeaths(world)) {
            var deaths = WexSenseClient.config().deaths();
            for (int i = deaths.size() - 1; i >= 0 && count < 128; i--) {
                var m = deaths.get(i);
                if (m.enabled && m.world.equals(world) && m.dimension.equals(dimension) && near(px, pz, m.x, m.z)) {
                    fixedY[count] = m.y + .5;
                    fixedNames[count] = null;
                    add(m.x + .5, m.z + .5, DEATH, WaypointBadge.DEATH_COLOR);
                }
            }
        }
        if (settings.markerOpacity > 0 && settings.waypoints) {
            var waypoints = WexSenseClient.config().waypoints();
            for (int i = 0; i < waypoints.size() && count < CAPACITY - RADAR_LIMIT; i++) {
                var m = waypoints.get(i);
                if (m.enabled && m.world.equals(world) && m.dimension.equals(dimension) && near(px, pz, m.x, m.z)) {
                    fixedY[count] = m.y + .5;
                    fixedNames[count] = m.name;
                    add(m.x + .5, m.z + .5, WAYPOINT, 0xff000000 | m.color);
                }
            }
        }
        fixedCount = count;
        if (settings.radar) {
            int tick = ++radarTick;
            var tickRate = client.level.tickRateManager();
            boolean frozen = !tickRate.runsNormally();
            Player player = client.player;
            Vec3 eye = player.getEyePosition();
            // Vanilla returns the client tracking store here, not the renderer's visible-entity list.
            // Entity Culling filters downstream; never use its frustum/occlusion flags for the radar.
            for (Entity entity : client.level.entitiesForRendering()) {
                if (near(px, pz, entity.getX(), entity.getZ()) && canShow(client, entity)
                        && settings.radarStyle(classify(entity)).visible()
                        && (!(entity instanceof Mob mob) || mob.getY() >= radarY - MOB_DEPTH_WITHOUT_VISIBILITY_CHECK
                            || hasOpenView(player, eye, mob))) candidates.add(entity);
            }
            if (candidates.size() > RADAR_LIMIT) {
                // In dense areas, keep players and nearby entities ahead of faraway clutter.
                candidates.sort(Comparator.<Entity>comparingInt(e -> e instanceof Player ? 0 : 1)
                        .thenComparingDouble(e -> {
                            double dx = e.getX() - px, dz = e.getZ() - pz;
                            return dx * dx + dz * dz;
                        }).thenComparingInt(Entity::getId));
            }
            int limit = Math.min(candidates.size(), RADAR_LIMIT);
            int sampled = 0;
            for (int i = 0; i < limit; i++) {
                Entity entity = candidates.get(i);
                entities[count] = entity;
                category[count] = classify(entity);
                if (!frozen || !tickRate.isEntityFrozen(entity)) {
                    EntityMotion sample = entityMotion.computeIfAbsent(entity, ignored -> new EntityMotion());
                    sample.update(entity, tick);
                    liveSamples[count] = sample;
                    sampled++;
                }
                add(entity.getX(), entity.getZ(), ENTITY, 0);
            }
            candidates.clear();
            if (entityMotion.size() > sampled) entityMotion.values().removeIf(sample -> sample.seenAt != tick);
        } else {
            entityMotion.clear();
        }
    }

    private static boolean hasOpenView(Player player, Vec3 eye, Mob mob) {
        // Test the head and body separately so a ledge hiding only part of the mob doesn't remove it.
        return clearRay(player, eye, mob.getEyePosition())
                || clearRay(player, eye, mob.getBoundingBox().getCenter());
    }

    private static boolean clearRay(Player player, Vec3 from, Vec3 to) {
        return player.level().clip(new ClipContext(from, to, ClipContext.Block.VISUAL, ClipContext.Fluid.NONE, player))
                .getType() == HitResult.Type.MISS;
    }

    private void updateAltitude(Player player) {
        if (altitudePlayer != player) {
            altitudePlayer = player;
            hasGround = false;
        }
        double y = player.getY();
        if (player.onGround() && !player.isPassenger()) {
            groundY = y;
            hasGround = true;
        } else if (player.isPassenger() || player.isInWater() || player.getAbilities().flying || player.isFallFlying()
                || Math.abs(y - groundY) > 1.75) {
            hasGround = false;
        }
        // Ordinary jumps keep the same threshold for testing line of sight; flights and falls use live height.
        radarY = hasGround ? groundY : y;
    }

    private void add(double wx, double wz, byte kind, int argb) {
        x[count] = wx;
        z[count] = wz;
        type[count] = kind;
        color[count++] = argb;
    }

    private static boolean near(double px, double pz, double x, double z) {
        return Math.abs(px - x) <= COLLECTION_RANGE && Math.abs(pz - z) <= COLLECTION_RANGE;
    }

    /** One-tick moving average of the client path, shared by all radar icons and captions. */
    private static final class EntityMotion {
        private double olderX, olderZ, oldX, oldZ, x, z;
        private int seenAt, entityTick;
        private boolean ready;

        void update(Entity entity, int tick) {
            seenAt = tick;
            int nextTick = entity.tickCount;
            double nextX = entity.getX(), nextZ = entity.getZ();
            // The client tick callback still runs while the world is paused; don't advance the sample.
            if (ready && entityTick == nextTick && x == nextX && z == nextZ) return;
            double startX = entity.xOld, startZ = entity.zOld;
            double dx = nextX - startX, dz = nextZ - startZ;
            if (dx * dx + dz * dz > SNAP_DISTANCE_SQUARED || ready && entityTick == nextTick) {
                startX = nextX;
                startZ = nextZ;
            }
            boolean consecutive = ready && nextTick == entityTick + 1 && x == startX && z == startZ;
            olderX = consecutive ? oldX : startX;
            olderZ = consecutive ? oldZ : startZ;
            oldX = startX;
            oldZ = startZ;
            x = nextX;
            z = nextZ;
            entityTick = nextTick;
            ready = true;
        }

        double x(float delta) { return smooth(olderX, oldX, x, delta); }
        double z(float delta) { return smooth(olderZ, oldZ, z, delta); }

        private static double smooth(double older, double old, double now, double t) {
            // Integrate the two adjacent linear segments across [t - 1, t]. The convex weights
            // never overshoot; both position and velocity agree on either side of a tick boundary.
            double previous = 1 - t;
            return old + .5 * (previous * previous * (older - old) + t * t * (now - old));
        }
    }
}
