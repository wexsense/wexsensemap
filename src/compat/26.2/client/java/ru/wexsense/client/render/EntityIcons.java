package ru.wexsense.client.render;

import static ru.wexsense.client.render.RadarIconRender.PLAYER_PORTRAIT;
import static ru.wexsense.client.render.RadarIconRender.PROJECTED_PORTRAIT;
import static ru.wexsense.client.render.RadarIconRender.RECT_PORTRAIT;
import static ru.wexsense.client.render.RadarIconRender.WARDEN_PORTRAIT;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.stream.Collectors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.ClientAvatarEntity;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.BoggedRenderState;
import net.minecraft.client.renderer.entity.state.ChickenRenderState;
import net.minecraft.client.renderer.entity.state.CopperGolemRenderState;
import net.minecraft.client.renderer.entity.state.CowRenderState;
import net.minecraft.client.renderer.entity.state.CreakingRenderState;
import net.minecraft.client.renderer.entity.state.FoxRenderState;
import net.minecraft.client.renderer.entity.state.GoatRenderState;
import net.minecraft.client.renderer.entity.state.HorseRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.entity.state.NautilusRenderState;
import net.minecraft.client.renderer.entity.state.PigRenderState;
import net.minecraft.client.renderer.entity.state.PufferfishRenderState;
import net.minecraft.client.renderer.entity.state.SalmonRenderState;
import net.minecraft.client.renderer.entity.state.SheepRenderState;
import net.minecraft.client.renderer.entity.state.TropicalFishRenderState;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.golem.CopperGolemOxidationLevels;
import net.minecraft.world.entity.animal.golem.SnowGolem;
import net.minecraft.world.entity.animal.nautilus.ZombieNautilusVariant;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.entity.projectile.ItemSupplier;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.SpawnEggItem;
import org.joml.Matrix3x2f;
import org.joml.Vector3f;
import ru.wexsense.client.render.RadarIconRender.Texels;

final class EntityIcons {
    private static final Portrait PLAYER_FACE = Portrait.rectangle(8 / 64f, 8 / 64f, 16 / 64f, 16 / 64f);
    private static final Portrait[] ORB_FRAMES = orbFrames();
    private static final Identifier ENDER_EYES = texture("enderman/enderman_eyes");
    private static final Identifier SPIDER_EYES = texture("spider/spider_eyes");
    private static final Identifier PHANTOM_EYES = texture("phantom/phantom_eyes");
    private static final Identifier CREEKING_EYES = texture("creaking/creaking_eyes");
    private static final Identifier BREEZE_EYES = texture("breeze/breeze_eyes");
    private static final Identifier DRAGON = texture("enderdragon/dragon");
    private static final Identifier DRAGON_EYES = texture("enderdragon/dragon_eyes");
    private static final Identifier DROWNED_OUTER = texture("zombie/drowned_outer_layer");
    private static final Identifier DROWNED_BABY_OUTER = texture("zombie/drowned_outer_layer_baby");
    private static final Identifier SHEEP_WOOL = texture("sheep/sheep_wool");
    private static final Identifier SHEEP_BABY_WOOL = texture("sheep/sheep_wool_baby");
    private static final Identifier SHEEP_UNDERCOAT = texture("sheep/sheep_wool_undercoat");
    private static final Identifier PUMPKIN = Identifier.withDefaultNamespace("textures/block/carved_pumpkin.png");
    private static final Identifier EXPERIENCE_ORB = texture("experience/experience_orb");
    private static final Identifier DRAGON_FIREBALL = texture("enderdragon/dragon_fireball");
    private static final Identifier FISHING_HOOK = texture("fishing/fishing_hook");
    private static final Identifier WITHER_SKULL = texture("wither/wither");
    private static final Identifier BLUE_WITHER_SKULL = texture("wither/wither_invulnerable");
    private static final Set<ModelLayerLocation> VANILLA_LAYERS = ModelLayers.getKnownLocations().collect(Collectors.toUnmodifiableSet());

    private final Map<ModelPart, Map<HeadShape, Portrait>> portraits = new IdentityHashMap<>();
    private final Map<ModelLayerLocation, ModelPart> bakedLayers = new HashMap<>();
    private final Map<Mob, MobIcon> mobIcons = new WeakHashMap<>();
    private MobIcon dragonIcon;
    private final Map<EntityType<?>, ModelIcon> objectIcons = new IdentityHashMap<>();
    private final Map<Identifier, TextureMask> textureMasks = new HashMap<>();
    private final Map<EntityType<?>, ItemStack> itemIcons = new IdentityHashMap<>();
    private final Map<Item, ItemStack> defaultStacks = new IdentityHashMap<>();
    private EntityModelSet models;
    private ResourceManager resources;

    void draw(GuiGraphicsExtractor gui, Minecraft client, Entity entity, float x, float y, int side, int rounding) {
        gui.pose().pushMatrix().translate(x - side * .5f, y - side * .5f);
        try {
            drawAtOrigin(gui, client, entity, side, rounding);
        } finally {
            gui.pose().popMatrix();
        }
    }

    private void drawAtOrigin(GuiGraphicsExtractor gui, Minecraft client, Entity entity, int side, int rounding) {
        int left = 0, top = 0;
        if (entity instanceof Avatar avatar) {
            var skin = avatar instanceof ClientAvatarEntity remote ? remote.getSkin() : DefaultPlayerSkin.get(avatar.getUUID());
            var texture = skin.body().texturePath();
            var pipeline = avatar.isModelPartShown(PlayerModelPart.HAT) ? PLAYER_PORTRAIT : RECT_PORTRAIT;
            new Layer(texture, PLAYER_FACE, -1).draw(gui, client, left, top, side, PLAYER_FACE.bounds, pipeline, 1f, rounding);
            return;
        }
        // Live item and block data matter for displays, dropped items, falling blocks and thrown items.
        ItemStack stack = switch (entity) {
            case ItemEntity item -> item.getItem();
            case Display.ItemDisplay display -> display.getItemStack();
            case Display.BlockDisplay display -> defaultStack(display.getBlockState().getBlock().asItem());
            case FallingBlockEntity block -> defaultStack(block.getBlockState().getBlock().asItem());
            case PrimedTnt tnt -> defaultStack(tnt.getBlockState().getBlock().asItem());
            case ItemSupplier supplier -> supplier.getItem();
            default -> ItemStack.EMPTY;
        };
        if (!stack.isEmpty()) {
            RadarIconRender.drawItem(gui, client, stack, side, entity.getId());
            return;
        }
        if (entity instanceof ExperienceOrb orb) {
            Portrait frame = ORB_FRAMES[orb.getIcon()];
            new Layer(EXPERIENCE_ORB, frame, 0xff9cff40).draw(gui, client, left, top, side, frame.bounds);
            return;
        }
        EntityType<?> type = entity.getType();
        if (type == EntityTypes.DRAGON_FIREBALL || type == EntityTypes.FISHING_BOBBER) {
            Identifier sprite = type == EntityTypes.DRAGON_FIREBALL ? DRAGON_FIREBALL : FISHING_HOOK;
            new Layer(sprite, Portrait.SQUARE, -1).draw(gui, client, left, top, side, Portrait.SQUARE.bounds);
            return;
        }
        if (entity instanceof Mob mob) {
            refreshModels(client);
            MobIcon icon = mobIcon(client, mob);
            if (icon != null && icon.framing != null) {
                var pipeline = mob.getType() == EntityTypes.WARDEN ? WARDEN_PORTRAIT
                        : icon.layers.size() == 1 && icon.layers.getFirst().portrait.axisAlignedFace
                                ? RECT_PORTRAIT : PROJECTED_PORTRAIT;
                float minAspect = hasFishProfile(type) ? 1f : type == EntityTypes.WITCH ? 0f : .82f;
                for (Layer layer : icon.layers) {
                    layer.draw(gui, client, left, top, side, icon.framing, pipeline, minAspect, rounding);
                }
                return;
            }
        } else if (entity instanceof WitherSkull skull) {
            refreshModels(client);
            var skin = skull.isDangerous() ? BLUE_WITHER_SKULL : WITHER_SKULL;
            Portrait portrait = portrait(bake(ModelLayers.WITHER_SKULL), HeadShape.HEAD);
            Layer layer = visibleLayer(skin, portrait, -1);
            if (layer != null) {
                layer.draw(gui, client, left, top, side, layer.portrait.bounds);
                return;
            }
        } else if (type == EntityTypes.EVOKER_FANGS || type == EntityTypes.LLAMA_SPIT || type == EntityTypes.SHULKER_BULLET) {
            refreshModels(client);
            ModelIcon icon = objectIcons.computeIfAbsent(type, this::objectIcon);
            if (icon.layer != null) {
                icon.layer.draw(gui, client, left, top, side, icon.layer.portrait.bounds);
                return;
            }
        }
        RadarIconRender.drawItem(gui, client, itemIcons.computeIfAbsent(type, this::itemIcon), side, 0);
    }

    private static Portrait[] orbFrames() {
        Portrait[] frames = new Portrait[16];
        for (int i = 0; i < frames.length; i++) {
            float u = (i % 4) / 4f, v = (i / 4) / 4f;
            frames[i] = Portrait.rectangle(u, v, u + .25f, v + .25f);
        }
        return frames;
    }

    private void refreshModels(Minecraft client) {
        EntityModelSet currentModels = client.getEntityModels();
        ResourceManager currentResources = client.getResourceManager();
        if (models != currentModels || resources != currentResources) {
            models = currentModels;
            resources = currentResources;
            portraits.clear();
            bakedLayers.clear();
            mobIcons.clear();
            dragonIcon = null;
            objectIcons.clear();
            textureMasks.clear();
        }
    }

    private MobIcon mobIcon(Minecraft client, Mob mob) {
        if (mob.getType() == EntityTypes.ENDER_DRAGON) {
            if (dragonIcon == null) dragonIcon = resolveDragon(mob);
            return dragonIcon;
        }
        // Resolve appearance at most twice per second for visible mobs. Animation/position
        // still render every frame; the minimap portrait only needs occasional variant updates.
        var dispatcher = client.getEntityRenderDispatcher();
        MobIcon icon = mobIcons.get(mob);
        if ((icon == null || mob.tickCount - icon.tick >= 10) && dispatcher.camera != null) {
            var renderer = dispatcher.getRenderer(mob);
            icon = renderer instanceof LivingEntityRenderer<?, ?, ?> living
                    ? resolve(mob, living) : icon(mob, List.of());
            mobIcons.put(mob, icon);
        }
        return icon;
    }

    private ItemStack defaultStack(Item item) {
        return defaultStacks.computeIfAbsent(item, Item::getDefaultInstance);
    }

    private ItemStack itemIcon(EntityType<?> type) {
        // Most placeable entities share their registry ID with their item: boats, rafts, minecarts,
        // frames, paintings, armor stands, etc. Resolve and retain the default stack once per type.
        Identifier id = EntityType.getKey(type);
        Item item = switch (id.getPath()) {
            case "spawner_minecart" -> Items.SPAWNER;
            case "command_block_minecart" -> Items.COMMAND_BLOCK;
            case "trident" -> Items.TRIDENT;
            case "leash_knot" -> Items.LEAD;
            case "block_display", "falling_block" -> Items.STONE;
            case "item_display", "item" -> Items.BUNDLE;
            case "breeze_wind_charge" -> Items.WIND_CHARGE;
            case "fireball", "small_fireball", "dragon_fireball" -> Items.FIRE_CHARGE;
            case "fishing_bobber" -> Items.FISHING_ROD;
            case "lightning_bolt" -> Items.LIGHTNING_ROD.weathering().unaffected();
            case "llama_spit" -> Items.SNOWBALL;
            case "ominous_item_spawner" -> Items.OMINOUS_BOTTLE;
            case "evoker_fangs" -> Items.EVOKER_SPAWN_EGG;
            case "shulker_bullet" -> Items.SHULKER_SHELL;
            case "wither_skull" -> Items.WITHER_SKELETON_SKULL;
            case "giant" -> Items.ZOMBIE_HEAD;
            case "illusioner" -> Items.BOW;
            default -> null;
        };
        if (!id.getNamespace().equals("minecraft")) item = null;
        if (item == null) item = BuiltInRegistries.ITEM.getValue(id);
        if (item == null || item == Items.AIR) item = SpawnEggItem.byId(type).map(Holder::value).orElse(null);
        // A name tag is a neutral marker for modded types without a portrait, item or egg.
        return defaultStack(item == null ? Items.NAME_TAG : item);
    }

    private ModelIcon objectIcon(EntityType<?> type) {
        if (type == EntityTypes.EVOKER_FANGS) {
            return modelIcon(ModelLayers.EVOKER_FANGS, "illager/evoker_fangs");
        }
        if (type == EntityTypes.LLAMA_SPIT) return modelIcon(ModelLayers.LLAMA_SPIT, "llama/llama_spit");
        return modelIcon(ModelLayers.SHULKER_BULLET, "shulker/spark");
    }

    private ModelIcon modelIcon(ModelLayerLocation layer, String texture) {
        return new ModelIcon(visibleLayer(texture(texture), portrait(bake(layer), HeadShape.OBJECT), -1));
    }

    private TextureMask readTextureMask(Identifier texture) {
        var resource = resources.getResource(texture);
        if (resource.isEmpty()) return TextureMask.EMPTY;
        try (var input = resource.get().open(); var image = NativeImage.read(input)) {
            int width = image.getWidth(), height = image.getHeight();
            BitSet visible = new BitSet(width * height);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    if ((image.getPixel(x, y) >>> 24) != 0) visible.set(y * width + x);
                }
            }
            return new TextureMask(width, height, visible);
        } catch (IOException e) {
            return TextureMask.EMPTY;
        }
    }

    @SuppressWarnings("unchecked")
    private <T extends LivingEntity, S extends LivingEntityRenderState> MobIcon resolve(
            Mob mob, LivingEntityRenderer<T, S, ?> renderer) {
        S state = renderer.createRenderState();
        // The dispatcher selected this renderer for this exact mob. Skip finalizeRenderState (world shadows).
        renderer.extractRenderState((T) mob, state, 1f);
        if (state instanceof FoxRenderState fox) fox.isSleeping = false; // Match the neutral, upright model pose.
        Identifier skin = renderer.getTextureLocation(state);
        EntityType<?> type = mob.getType();
        ModelLayerLocation variant = variantLayer(type, state);
        ModelPart root = variant == null ? renderer.getModel().root() : bake(variant);
        HeadShape shape = headShape(type, state);
        Portrait base = portrait(root, shape);
        List<Layer> layers = new ArrayList<>(3);
        if (mob instanceof SnowGolem snow && snow.hasPumpkin()
                && addLayer(layers, PUMPKIN, Portrait.SQUARE, -1)) {
            return icon(mob, layers);
        }
        int tint = state instanceof TropicalFishRenderState fish ? fish.baseColor | 0xff000000 : -1;
        if (!addLayer(layers, skin, base, tint)) return icon(mob, List.of());
        if (state instanceof SheepRenderState sheep) {
            int woolColor = sheep.getWoolColor() | 0xff000000;
            if (!sheep.isSheared) {
                var wool = sheep.isBaby ? ModelLayers.SHEEP_BABY_WOOL : ModelLayers.SHEEP_WOOL;
                var woolTexture = sheep.isBaby ? SHEEP_BABY_WOOL : SHEEP_WOOL;
                // The wool's opaque front is behind the muzzle, not an overlay over the eyes.
                if (addLayer(layers, woolTexture, portrait(bake(wool), shape), woolColor)) {
                    layers.addFirst(layers.removeLast());
                }
            }
            // 26.3 uses a separate baby coat and renders the undercoat only on adults.
            if (!sheep.isBaby && (sheep.isJebSheep || sheep.woolColor != DyeColor.WHITE)) {
                addLayer(layers, SHEEP_UNDERCOAT, portrait(bake(ModelLayers.SHEEP_WOOL_UNDERCOAT), shape), woolColor);
            }
        } else if (type == EntityTypes.SLIME) {
            addLayer(layers, skin, portrait(bake(ModelLayers.SLIME_OUTER), shape), -1);
        } else if (type == EntityTypes.DROWNED) {
            var outer = state.isBaby ? ModelLayers.DROWNED_BABY_OUTER_LAYER : ModelLayers.DROWNED_OUTER_LAYER;
            addLayer(layers, state.isBaby ? DROWNED_BABY_OUTER : DROWNED_OUTER, portrait(bake(outer), shape), -1);
        } else if (type == EntityTypes.STRAY || type == EntityTypes.BOGGED) {
            var outer = type == EntityTypes.STRAY ? ModelLayers.STRAY_OUTER_LAYER : ModelLayers.BOGGED_OUTER_LAYER;
            addLayer(layers, texture(type == EntityTypes.STRAY ? "skeleton/stray_overlay" : "skeleton/bogged_overlay"),
                    portrait(bake(outer), shape), -1);
        } else if (state instanceof TropicalFishRenderState fish) {
            boolean small = variant.equals(ModelLayers.TROPICAL_FISH_SMALL);
            int patternIndex = (fish.pattern.getPackedId() >>> 8) + 1;
            var pattern = texture("fish/tropical_" + (small ? 'a' : 'b') + "_pattern_" + patternIndex);
            // The world renderer inflates the pattern model to prevent Z-fighting. Our GUI
            // overlay is drawn on top, so reuse the base geometry to keep the markings aligned.
            addLayer(layers, pattern, base, fish.patternColor | 0xff000000);
        } else if (state instanceof HorseRenderState horse) {
            String markings = switch (horse.markings) {
                case NONE -> null;
                case WHITE -> "white";
                case WHITE_FIELD -> "whitefield";
                case WHITE_DOTS -> "whitedots";
                case BLACK_DOTS -> "blackdots";
            };
            if (markings != null) {
                addLayer(layers, texture("horse/horse_markings_" + markings + (horse.isBaby ? "_baby" : "")), base, -1);
            }
        } else if (type == EntityTypes.BREEZE) {
            addLayer(layers, BREEZE_EYES, portrait(bake(ModelLayers.BREEZE_EYES), HeadShape.BREEZE_EYES), -1);
        } else if (state instanceof CreakingRenderState creaking && creaking.eyesGlowing) {
            addLayer(layers, CREEKING_EYES, portrait(bake(ModelLayers.CREAKING_EYES), shape), -1);
        } else {
            Identifier eyes = type == EntityTypes.ENDERMAN ? ENDER_EYES
                    : type == EntityTypes.SPIDER || type == EntityTypes.CAVE_SPIDER ? SPIDER_EYES
                    : type == EntityTypes.PHANTOM ? PHANTOM_EYES
                    : state instanceof CopperGolemRenderState copper
                            ? CopperGolemOxidationLevels.getOxidationLevel(copper.weathering).eyeTexture() : null;
            addLayer(layers, eyes, base, -1);
        }
        return icon(mob, layers);
    }

    private MobIcon resolveDragon(Mob mob) {
        Portrait head = portrait(bake(ModelLayers.ENDER_DRAGON), HeadShape.HEAD);
        List<Layer> layers = new ArrayList<>(2);
        if (addLayer(layers, DRAGON, head, -1)) addLayer(layers, DRAGON_EYES, head, -1);
        return icon(mob, layers);
    }

    private boolean addLayer(List<Layer> layers, Identifier texture, Portrait portrait, int color) {
        Layer layer = visibleLayer(texture, portrait, color);
        if (layer == null) return false;
        layers.add(layer);
        return true;
    }

    private Layer visibleLayer(Identifier texture, Portrait portrait, int color) {
        if (texture == null || portrait.faces.isEmpty()) return null;
        Portrait visible = textureMasks.computeIfAbsent(texture, this::readTextureMask).visibleFaces(portrait);
        return visible.faces.isEmpty() ? null : new Layer(texture, visible, color);
    }

    private static MobIcon icon(Mob mob, List<Layer> layers) {
        Bounds framing = null;
        for (Layer layer : layers) {
            Bounds bounds = layer.portrait.bounds;
            framing = framing == null ? bounds : framing.union(bounds);
        }
        return new MobIcon(mob.tickCount, layers, framing);
    }

    private static ModelLayerLocation variantLayer(EntityType<?> type, LivingEntityRenderState state) {
        boolean baby = state.isBaby;
        // Piglets and chicks share geometry across climates but keep their variant textures.
        if (state instanceof PigRenderState pig && pig.variant != null) return baby ? ModelLayers.PIG_BABY
                : switch (pig.variant.modelAndTexture().model()) {
                    case COLD -> ModelLayers.COLD_PIG;
                    default -> ModelLayers.PIG;
                };
        if (state instanceof CowRenderState cow && cow.variant != null) return switch (cow.variant.modelAndTexture().model()) {
            case COLD -> baby ? ModelLayers.COLD_COW_BABY : ModelLayers.COLD_COW;
            case WARM -> baby ? ModelLayers.WARM_COW_BABY : ModelLayers.WARM_COW;
            default -> baby ? ModelLayers.COW_BABY : ModelLayers.COW;
        };
        if (state instanceof ChickenRenderState chicken && chicken.variant != null) return baby ? ModelLayers.CHICKEN_BABY
                : switch (chicken.variant.modelAndTexture().model()) {
                    case COLD -> ModelLayers.COLD_CHICKEN;
                    default -> ModelLayers.CHICKEN;
                };
        if (type == EntityTypes.ZOMBIE_NAUTILUS && state instanceof NautilusRenderState nautilus && nautilus.variant != null) {
            return nautilus.variant.modelAndTexture().model() == ZombieNautilusVariant.ModelType.WARM
                    ? ModelLayers.ZOMBIE_NAUTILUS_CORAL : ModelLayers.ZOMBIE_NAUTILUS;
        }
        if (state instanceof PufferfishRenderState fish) return switch (fish.puffState) {
            case 0 -> ModelLayers.PUFFERFISH_SMALL;
            case 1 -> ModelLayers.PUFFERFISH_MEDIUM;
            default -> ModelLayers.PUFFERFISH_BIG;
        };
        if (state instanceof SalmonRenderState salmon) return switch (salmon.variant) {
            case SMALL -> ModelLayers.SALMON_SMALL;
            case LARGE -> ModelLayers.SALMON_LARGE;
            default -> ModelLayers.SALMON;
        };
        if (state instanceof TropicalFishRenderState fish) return switch (fish.pattern.base()) {
            case SMALL -> ModelLayers.TROPICAL_FISH_SMALL;
            case LARGE -> ModelLayers.TROPICAL_FISH_LARGE;
        };
        // getModel() can still hold the previous entity's baby/variant model after world submission.
        Identifier id = EntityType.getKey(type);
        if (baby) {
            var babyLayer = new ModelLayerLocation(id.withPath(id.getPath() + "_baby"), "main");
            if (VANILLA_LAYERS.contains(babyLayer)) return babyLayer;
        }
        var adultLayer = new ModelLayerLocation(id, "main");
        return VANILLA_LAYERS.contains(adultLayer) ? adultLayer : null;
    }

    private static boolean hasFishProfile(EntityType<?> type) {
        return type == EntityTypes.COD || type == EntityTypes.SALMON || type == EntityTypes.TROPICAL_FISH
                || type == EntityTypes.PUFFERFISH || type == EntityTypes.TADPOLE;
    }

    private static HeadShape headShape(EntityType<?> type, LivingEntityRenderState state) {
        if (type == EntityTypes.WARDEN) return HeadShape.WARDEN;
        if (type == EntityTypes.WITCH) return HeadShape.WITCH;
        if (type == EntityTypes.WITHER) return HeadShape.WITHER;
        if (type == EntityTypes.GUARDIAN || type == EntityTypes.ELDER_GUARDIAN) return HeadShape.GUARDIAN;
        if (type == EntityTypes.SLIME) return HeadShape.SLIME;
        if (type == EntityTypes.MAGMA_CUBE) return HeadShape.MAGMA;
        if (type == EntityTypes.SILVERFISH || type == EntityTypes.ENDERMITE) return HeadShape.SEGMENT;
        if (type == EntityTypes.BEE) return HeadShape.BEE;
        if (type == EntityTypes.HAPPY_GHAST) return HeadShape.HAPPY_GHAST;
        if (type == EntityTypes.SQUID || type == EntityTypes.GLOW_SQUID) return HeadShape.SQUID;
        if (hasFishProfile(type)) return HeadShape.FISH_PROFILE;
        if (type == EntityTypes.GHAST || type == EntityTypes.STRIDER) return HeadShape.BODY;
        if (type == EntityTypes.NAUTILUS || type == EntityTypes.ZOMBIE_NAUTILUS) return HeadShape.NAUTILUS;
        if (state instanceof GoatRenderState goat && (!goat.hasLeftHorn || !goat.hasRightHorn)) {
            if (!goat.hasLeftHorn && !goat.hasRightHorn) return HeadShape.GOAT_NO_HORNS;
            return goat.hasLeftHorn ? HeadShape.GOAT_LEFT_HORN : HeadShape.GOAT_RIGHT_HORN;
        }
        if (state instanceof BoggedRenderState bogged && bogged.isSheared) return HeadShape.BOGGED_SHEARED;
        return HeadShape.HEAD;
    }

    private ModelPart bake(ModelLayerLocation layer) {
        return bakedLayers.computeIfAbsent(layer, models::bakeLayer);
    }

    private Portrait portrait(ModelPart root, HeadShape shape) {
        return portraits.computeIfAbsent(root, key -> new EnumMap<>(HeadShape.class))
                .computeIfAbsent(shape, key -> project(root, shape));
    }

    private static Portrait project(ModelPart root, HeadShape shape) {
        // Model parts may still be animated from world rendering. Use their baked neutral pose
        // during traversal, then restore it so this HUD does not change how entities render.
        var parts = root.getAllParts();
        // ModelPart.storePose() omits scale.
        var poses = parts.stream().map(part -> new PartPose(part.x, part.y, part.z,
                part.xRot, part.yRot, part.zRot, part.xScale, part.yScale, part.zScale)).toList();
        List<Face> faces = new ArrayList<>();
        PoseStack view = new PoseStack();
        // A small tilt keeps horizontal fins (especially the pufferfish's) from disappearing edge-on.
        if (shape == HeadShape.FISH_PROFILE) view.mulPose(Axis.XP.rotationDegrees(12));
        if (shape.yaw != 0) view.mulPose(Axis.YP.rotationDegrees(shape.yaw));
        try {
            parts.forEach(ModelPart::resetPose);
            root.visit(view, (pose, path, index, cube) -> {
                if (!shape.contains(path)) return;
                Vector3f point = new Vector3f();
                boolean tendril = shape == HeadShape.WARDEN && path.endsWith("_tendril");
                boolean witchHat = shape == HeadShape.WITCH && path.startsWith("/head/hat");
                float seam = 0;
                if (tendril) {
                    pose.pose().transformPosition(0, 0, 0, point);
                    seam = point.x;
                }
                // Thin fins and tails often have artwork on just one side of the plane.
                // Keep both candidate faces and let the texture mask discard transparent ones.
                boolean twoSided = shape == HeadShape.FISH_PROFILE
                        && (cube.minX == cube.maxX || cube.minY == cube.maxY || cube.minZ == cube.maxZ);
                // In vanilla model space the front is normally -Z; +Y already points down.
                for (var polygon : cube.polygons) {
                    if (!twoSided && pose.transformNormal(polygon.normal(), point).z >= -.001f) continue;
                    float depth = 0;
                    Vertex[] vertices = new Vertex[4];
                    for (int i = 0; i < vertices.length; i++) {
                        var vertex = polygon.vertices()[i];
                        pose.pose().transformPosition(vertex.worldX(), vertex.worldY(), vertex.worldZ(), point);
                        depth += point.z;
                        // Keep the warden's tendrils recognizable without letting them set the scale of its face.
                        float x = tendril ? seam + (point.x - seam) * .16f : point.x;
                        // Keep the brim visible, but spend more of the portrait on the face than on the crown.
                        if (witchHat) x *= .8f;
                        float brim = -8.5f / 16;
                        float y = witchHat && !path.equals("/head/hat")
                                ? brim + (point.y - brim) * .32f : point.y;
                        vertices[i] = new Vertex(x, y, vertex.u(), vertex.v());
                    }
                    float area = winding(vertices);
                    if (Math.abs(area) < 1e-8f || !Float.isFinite(area)) continue;
                    // Match the winding of vanilla GUI blits, preserving each vertex's UV.
                    if (area > 0) {
                        Vertex swap = vertices[1];
                        vertices[1] = vertices[3];
                        vertices[3] = swap;
                    }
                    faces.add(new Face(vertices, depth));
                }
            });
        } finally {
            for (int i = 0; i < parts.size(); i++) parts.get(i).loadPose(poses.get(i));
        }
        faces.sort(Comparator.comparingDouble(Face::depth).reversed());
        return Portrait.of(faces);
    }

    private static float winding(Vertex[] v) {
        return (v[1].x - v[0].x) * (v[2].y - v[0].y) - (v[1].y - v[0].y) * (v[2].x - v[0].x);
    }

    private static Identifier texture(String name) {
        return Identifier.withDefaultNamespace("textures/entity/" + name + ".png");
    }

    private enum HeadShape {
        HEAD, WITCH, WARDEN, WITHER, GUARDIAN, SLIME, MAGMA, SEGMENT, BEE, BODY, HAPPY_GHAST, SQUID, BREEZE_EYES,
        GOAT_NO_HORNS, GOAT_LEFT_HORN, GOAT_RIGHT_HORN, BOGGED_SHEARED, OBJECT(28),
        // Fish read by their side silhouettes: keep the full body, tail, and fins.
        FISH_PROFILE(90),
        // Nautilus mouths point toward +Z. Offset the head-on angle slightly to show an eye.
        NAUTILUS(155);

        private final float yaw;

        HeadShape() {
            this(0);
        }

        HeadShape(float yaw) {
            this.yaw = yaw;
        }

        boolean contains(String path) {
            String part = path.substring(path.lastIndexOf('/') + 1);
            boolean head = part.equals("head") || path.contains("/head/") || part.equals("hat");
            return switch (this) {
                case OBJECT, FISH_PROFILE -> true;
                case WITHER -> part.equals("center_head") || part.equals("left_head") || part.equals("right_head");
                case GUARDIAN -> part.equals("head") || part.equals("eye");
                case SLIME -> part.equals("cube") || part.endsWith("_eye") || part.equals("mouth");
                case MAGMA -> part.startsWith("cube") || part.equals("inside_cube");
                case SEGMENT -> part.equals("segment0");
                case BEE -> part.equals("body") || part.endsWith("_antenna");
                case BODY -> part.equals("body") || part.endsWith("_eye");
                case HAPPY_GHAST -> part.equals("body") || part.equals("inner_body");
                case SQUID -> part.equals("body");
                case BREEZE_EYES -> part.equals("eyes");
                case NAUTILUS -> part.equals("body") || part.endsWith("_mouth");
                case GOAT_NO_HORNS -> head && !part.endsWith("_horn");
                case GOAT_LEFT_HORN -> head && !part.equals("right_horn");
                case GOAT_RIGHT_HORN -> head && !part.equals("left_horn");
                case BOGGED_SHEARED -> head && !path.contains("/mushrooms/");
                case WITCH, WARDEN -> head;
                case HEAD -> head || (path.startsWith("/head_parts/") && !part.equals("mane"));
            };
        }
    }

    private record ModelIcon(Layer layer) {}
    private record MobIcon(int tick, List<Layer> layers, Bounds framing) {}
    private record Vertex(float x, float y, float u, float v) {}
    private record Face(Vertex[] vertices, float depth, Bounds uv) {
        Face(Vertex[] vertices, float depth) {
            this(vertices, depth, uvBounds(vertices));
        }

        private static Bounds uvBounds(Vertex[] vertices) {
            float u0 = 1, v0 = 1, u1 = 0, v1 = 0;
            for (Vertex vertex : vertices) {
                u0 = Math.min(u0, vertex.u); u1 = Math.max(u1, vertex.u);
                v0 = Math.min(v0, vertex.v); v1 = Math.max(v1, vertex.v);
            }
            return new Bounds(u0, v0, u1, v1);
        }
    }
    private record Bounds(float x0, float y0, float x1, float y1) {
        Bounds union(Bounds other) {
            return new Bounds(Math.min(x0, other.x0), Math.min(y0, other.y0),
                    Math.max(x1, other.x1), Math.max(y1, other.y1));
        }
    }

    private record Portrait(List<Face> faces, Bounds bounds, boolean axisAlignedFace) {
        static final Portrait EMPTY = new Portrait(List.of(), null, false);
        static final Portrait SQUARE = rectangle(0, 0, 1, 1);

        static Portrait rectangle(float u0, float v0, float u1, float v1) {
            return of(List.of(new Face(new Vertex[] {
                    new Vertex(0, 0, u0, v0), new Vertex(0, 1, u0, v1),
                    new Vertex(1, 1, u1, v1), new Vertex(1, 0, u1, v0)
            }, 0)));
        }

        static Portrait of(List<Face> faces) {
            if (faces.isEmpty()) return EMPTY;
            float x0 = Float.POSITIVE_INFINITY, x1 = Float.NEGATIVE_INFINITY;
            float y0 = Float.POSITIVE_INFINITY, y1 = Float.NEGATIVE_INFINITY;
            for (Face face : faces) for (Vertex v : face.vertices) {
                x0 = Math.min(x0, v.x); x1 = Math.max(x1, v.x);
                y0 = Math.min(y0, v.y); y1 = Math.max(y1, v.y);
            }
            Bounds bounds = new Bounds(x0, y0, x1, y1);
            return new Portrait(faces, bounds, faces.size() == 1 && axisAligned(faces.getFirst(), bounds));
        }

        private static boolean axisAligned(Face face, Bounds bounds) {
            final float epsilon = 1e-6f;
            if (bounds.x1 - bounds.x0 <= epsilon || bounds.y1 - bounds.y0 <= epsilon) return false;
            for (Vertex vertex : face.vertices) {
                // Either UV direction may be mirrored, but each boundary must remain axis-aligned.
                if (Math.min(Math.abs(vertex.x - bounds.x0), Math.abs(vertex.x - bounds.x1)) > epsilon
                        || Math.min(Math.abs(vertex.y - bounds.y0), Math.abs(vertex.y - bounds.y1)) > epsilon) return false;
            }
            Vertex a = face.vertices[0], b = face.vertices[1], c = face.vertices[3];
            Vertex u = a.u != b.u ? b : c, v = a.v != b.v ? b : c;
            return u != v && Math.abs(u.y - a.y) < epsilon && Math.abs(v.x - a.x) < epsilon;
        }
    }

    private record TextureMask(int width, int height, BitSet visible, Map<Portrait, Portrait> filtered) {
        static final TextureMask EMPTY = new TextureMask(0, 0, new BitSet());

        TextureMask(int width, int height, BitSet visible) {
            this(width, height, visible, new IdentityHashMap<>());
        }

        Portrait visibleFaces(Portrait portrait) {
            if (visible.isEmpty()) return Portrait.EMPTY;
            return filtered.computeIfAbsent(portrait, source -> {
                List<Face> faces = new ArrayList<>(source.faces.size());
                for (Face original : source.faces) {
                    Face cropped = crop(original);
                    if (cropped != null) faces.add(cropped);
                }
                return Portrait.of(faces);
            });
        }

        private Face crop(Face face) {
            Vertex[] points = face.vertices;
            float u0 = face.uv.x0, v0 = face.uv.y0, u1 = face.uv.x1, v1 = face.uv.y1;
            // Bound the portrait by visible texels, not the transparent geometry around them.
            int x0 = Math.max(0, (int) Math.ceil(u0 * width - .5f));
            int x1 = Math.min(width - 1, (int) Math.floor(u1 * width - .5f));
            int y0 = Math.max(0, (int) Math.ceil(v0 * height - .5f));
            int y1 = Math.min(height - 1, (int) Math.floor(v1 * height - .5f));
            if (x0 > x1 || y0 > y1 || u0 == u1 || v0 == v1) return null;
            int minX = width, maxX = -1, minY = height, maxY = -1;
            for (int y = y0; y <= y1; y++) {
                int row = y * width, end = row + x1;
                int first = visible.nextSetBit(row + x0);
                if (first < 0 || first > end) continue;
                minX = Math.min(minX, first - row);
                maxX = Math.max(maxX, visible.previousSetBit(end) - row);
                minY = Math.min(minY, y);
                maxY = y;
            }
            if (maxX < minX) return null;

            // Keep the geometry at texel edges; the shader clamps samples within this UV rectangle.
            Vertex origin = points[0];
            Vertex alongU = points[1].u != origin.u ? points[1] : points[3];
            Vertex alongV = points[1].v != origin.v ? points[1] : points[3];
            if (alongU == alongV || alongU.u == origin.u || alongV.v == origin.v) return face;
            Vertex[] cropped = new Vertex[4];
            for (int i = 0; i < cropped.length; i++) {
                boolean left = points[i].u == u0, top = points[i].v == v0;
                float u = (left ? minX : maxX + 1) / (float) width;
                float v = (top ? minY : maxY + 1) / (float) height;
                float s = (u - origin.u) / (alongU.u - origin.u);
                float t = (v - origin.v) / (alongV.v - origin.v);
                cropped[i] = new Vertex(origin.x + (alongU.x - origin.x) * s + (alongV.x - origin.x) * t,
                        origin.y + (alongU.y - origin.y) * s + (alongV.y - origin.y) * t,
                        u, v);
            }
            return new Face(cropped, face.depth);
        }
    }

    private record Layer(Identifier texture, Portrait portrait, int color) {
        void draw(GuiGraphicsExtractor gui, Minecraft client, int left, int top, int side, Bounds framing) {
            draw(gui, client, left, top, side, framing, portrait.axisAlignedFace ? RECT_PORTRAIT : PROJECTED_PORTRAIT, 1f, 0);
        }

        void draw(GuiGraphicsExtractor gui, Minecraft client, int left, int top, int side, Bounds framing, RenderPipeline pipeline,
                  float minAspect, int rounding) {
            Matrix3x2f pose = new Matrix3x2f(gui.pose());
            ScreenRectangle clip = gui.scissorStack.peek();
            // Expand by a physical pixel for filtering, then round the GUI bounds outward.
            ScreenRectangle bounds = new ScreenRectangle(left - 1, top - 1, side + 2, side + 2).transformMaxBounds(pose);
            bounds = new ScreenRectangle(bounds.left(), bounds.top(), bounds.width() + 1, bounds.height() + 1);
            if (clip != null) bounds = bounds.intersection(clip);
            if (bounds == null) return;
            float width = framing.x1 - framing.x0, height = framing.y1 - framing.y0;
            float extent = Math.max(width, height);
            if (!(width > 0 && height > 0)) return;
            // Fill the same visible slot for normal heads, but don't stretch flat silhouettes
            // (e.g. a fish or the wither's row of heads) to a square.
            float scaleX = side / Math.max(width, minAspect * extent);
            float scaleY = side / Math.max(height, minAspect * extent);
            pose.translate(left + (side - (framing.x0 + framing.x1) * scaleX) / 2f,
                    top + (side - (framing.y0 + framing.y1) * scaleY) / 2f).scale(scaleX, scaleY);
            var setup = HudQuads.pixelTexture(client, texture);
            gui.guiRenderState.addGuiElement(new FaceRender(portrait.faces, pose, setup, clip, bounds, color,
                    pipeline, framing, rounding / 100f, scaleX, scaleY));
        }
    }

    private record FaceRender(List<Face> faces, Matrix3x2f pose, TextureSetup textureSetup,
                              ScreenRectangle scissorArea, ScreenRectangle bounds, int color,
                              RenderPipeline pipeline, Bounds framing, float rounding, float scaleX,
                              float scaleY) implements GuiElementRenderState {
        @Override
        public void buildVertices(VertexConsumer consumer) {
            float width = framing.x1 - framing.x0, height = framing.y1 - framing.y0;
            for (Face face : faces) {
                Bounds uv = face.uv;
                Texels texels = Texels.of(textureSetup, uv.x0, uv.y0, uv.x1, uv.y1);
                paddedFace(consumer, face, texels, width, height);
            }
        }

        private void paddedFace(VertexConsumer consumer, Face face, Texels texels, float width, float height) {
            Vertex a = face.vertices[0], b = face.vertices[1], c = face.vertices[3];
            // The projected face can be slanted or mirrored; recover its local UV axes.
            Vertex u = a.u != b.u ? b : c, v = a.v != b.v ? b : c;
            float ux = u.x - a.x, uy = u.y - a.y, vx = v.x - a.x, vy = v.y - a.y;
            double area = (double) ux * vy - (double) uy * vx;
            if (area == 0) return;
            // Pad the screen-aligned bounds by one pixel. The inverse projection extends UVs
            // continuously across the pad and avoids oversized quads for nearly edge-on faces.
            float x0 = a.x + Math.min(0, ux) + Math.min(0, vx) - 1 / scaleX;
            float x1 = a.x + Math.max(0, ux) + Math.max(0, vx) + 1 / scaleX;
            float y0 = a.y + Math.min(0, uy) + Math.min(0, vy) - 1 / scaleY;
            float y1 = a.y + Math.max(0, uy) + Math.max(0, vy) + 1 / scaleY;
            for (int i = 0; i < 4; i++) {
                float x = i < 2 ? x0 : x1, y = i == 0 || i == 3 ? y0 : y1;
                double dx = (double) x - a.x, dy = (double) y - a.y;
                float s = (float) ((dx * vy - dy * vx) / area);
                float t = (float) ((ux * dy - uy * dx) / area);
                // Normal.xy is packed to [-1, 1]. Leave room for the padded vertices;
                // the mob shader restores the head-wide rounding coordinates.
                float px = (x - framing.x0) / width - .5f;
                float py = (y - framing.y0) / height - .5f;
                texels.write(consumer.addVertexWith2DPose(pose, x, y)
                        .setUv(a.u + s * (u.u - a.u), a.v + t * (v.v - a.v)).setColor(color))
                        .setNormal(px, py, rounding);
            }
        }
    }
}
