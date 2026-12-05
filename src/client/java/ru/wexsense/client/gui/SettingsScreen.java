package ru.wexsense.client.gui;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import ru.wexsense.client.WexSenseClient;
import ru.wexsense.client.config.ConfigStore;
import ru.wexsense.client.config.ConfigStore.RadarCategory;
import ru.wexsense.client.config.ConfigStore.RadarStyle;
import ru.wexsense.client.config.ConfigStore.Settings;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

public final class SettingsScreen extends MenuScreen {
    private static final Tab[] TABS = Tab.values();
    private static final int CLEAR_WIDTH = 22;
    private static final int SEARCH_Y = 34;
    private static final int TABS_Y = SEARCH_Y + CONTROL_HEIGHT + GAP;

    private Tab tab = Tab.MINIMAP;
    private String query = "";
    private EditBox search;
    private Button clearSearch;
    private Button clearCacheButton;
    private Component cacheSizeLabel;
    private StringWidget activeProfile;
    private int contentTop;
    private int saveDelay;
    private int cacheSizeDelay;
    private long cacheBytes = -1;
    private CompletableFuture<Long> cacheSizeRequest;

    public SettingsScreen(Screen parent) {
        super(parent, text("title"));
    }

    public static Screen openMarkerManagement() {
        return new MarkerScreens.Waypoints(null);
    }

    @Override
    protected void addHeader() {
        Component searchable = text("search");
        int searchWidth = Math.max(1, panelWidth - CLEAR_WIDTH - GAP);
        search = addRenderableWidget(new EditBox(font, left, SEARCH_Y, searchWidth, CONTROL_HEIGHT, searchable));
        search.setHint(searchable);
        search.setMaxLength(100);
        search.setValue(query);
        var clearLabel = text("search.clear");
        clearSearch = headerButton(Component.literal("×"), clearLabel, left + panelWidth - CLEAR_WIDTH, SEARCH_Y,
                CLEAR_WIDTH, () -> search.setValue(""));
        setTooltip(clearSearch, clearLabel);
        clearSearch.active = !query.isEmpty();
        search.setResponder(input -> {
            query = input;
            clearSearch.active = !query.isEmpty();
            if (!clearSearch.active && getFocused() == clearSearch) setInitialFocus(search);
            resetBodyScroll();
        });

        int[] naturalWidths = new int[TABS.length];
        int totalWidth = (TABS.length - 1) * GAP;
        for (int i = 0; i < TABS.length; i++) {
            naturalWidths[i] = font.width(TABS[i].label()) + 14;
            totalWidth += naturalWidths[i];
        }
        boolean showProfile = height >= 166;
        boolean wrap = height >= 190 && totalWidth > panelWidth;
        int columns = wrap ? (TABS.length + 1) / 2 : TABS.length;
        boolean natural = !wrap && totalWidth <= panelWidth;
        int spareWidth = panelWidth - totalWidth;
        int x = left;
        for (int i = 0; i < TABS.length; i++) {
            Tab choice = TABS[i];
            int col = i % columns;
            int y = TABS_Y + (i / columns) * ROW_HEIGHT;
            int w = natural ? naturalWidths[i] + spareWidth * (i + 1) / columns - spareWidth * i / columns
                    : cellWidth(col, columns);
            headerButton(choice.label(), natural ? x : cellStart(col, columns), y, w,
                    () -> selectTab(choice), () -> tab == choice && query.isBlank());
            x += w + GAP;
        }
        int tabsEnd = TABS_Y + ((TABS.length - 1) / columns) * ROW_HEIGHT + CONTROL_HEIGHT;
        activeProfile = showProfile ? addRenderableOnly(label(Component.empty(), left, tabsEnd + 8, panelWidth)) : null;
        contentTop = tabsEnd + (showProfile ? 22 : GAP);
    }

    private void selectTab(Tab choice) {
        if (tab == choice && query.isEmpty()) return;
        tab = choice;
        search.setValue("");
        resetBodyScroll();
    }

    @Override
    protected int bodyTop() { return contentTop; }

    @Override
    protected Button addFooterActions(int y, int x, int available) {
        Component reset = text("settings.reset");
        Component back = CommonComponents.GUI_BACK;
        int resetWidth = Math.max(1, Math.min(font.width(reset) + 16, (available - GAP) * 2 / 3));
        int backWidth = Math.max(1, Math.min(font.width(back) + 24, available - resetWidth - GAP));
        int start = x + (available - resetWidth - backWidth - GAP) / 2;
        footerButton(reset, start, y, resetWidth, () -> reset(WexSenseClient.config()));
        return footerButton(back, start + resetWidth + GAP, y, backWidth, this::onClose);
    }

    private void reset(ConfigStore config) {
        confirmProfileAction(config, "settings.reset", config::resetActiveSettings, text("settings.reset"));
    }

    @Override
    protected void addRows(List<Row> rows) {
        clearCacheButton = null;
        ConfigStore config = WexSenseClient.config();
        if (activeProfile != null) {
            activeProfile.setMessage(text("profile.active", activeName(config)).withColor(SECONDARY));
            revealLongLabel(activeProfile, activeProfile.getMessage());
        }
        if (query.isBlank()) {
            addTabRows(rows, tab, config, Search.ALL);
        } else {
            String[] terms = query.strip().toLowerCase(Locale.ROOT).split("\\s+");
            for (Tab choice : TABS) addTabRows(rows, choice, config, new Search(choice.label().getString(), "", terms));
            if (rows.isEmpty()) addLabel(rows, text("search.empty").withColor(SECONDARY));
        }
    }

    private void addTabRows(List<Row> rows, Tab choice, ConfigStore config, Search match) {
        Settings s = config.active();
        switch (choice) {
            case MINIMAP -> {
                group(rows, match, "layout", section -> {
                    action(rows, section, "layout.edit", () -> minecraft.gui.setScreen(new LayoutEditorScreen(this)), "option.size");
                    toggle(rows, section, "enabled", s.enabled, v -> s.enabled = v);
                    cycle(rows, section, "corner", s.corner, ConfigStore.Corner.values(), v -> {
                        s.corner = v;
                        if (s.centerX) s.offsetX = 0;
                        if (s.centerY) s.offsetY = 0;
                        s.centerX = s.centerY = false;
                    });
                    toggle(rows, section, "rotate_with_player", s.rotateWithPlayer, v -> s.rotateWithPlayer = v);
                });
                group(rows, match, "appearance", section -> {
                    slider(rows, section, "rounding", "percent", 0, 100, s.rounding, v -> s.rounding = v);
                    slider(rows, section, "glass", "percent", 0, 100, s.glass, v -> s.glass = v);
                    toggle(rows, section, "blur", s.blur, v -> s.blur = v);
                });
                group(rows, match, "navigation", section -> {
                    slider(rows, section, "map_span", "blocks", Settings.MIN_MAP_SPAN, Settings.MAX_MAP_SPAN,
                            s.mapSpan, v -> s.mapSpan = v);
                    toggle(rows, section, "smart_wheel", s.smartWheel, v -> s.smartWheel = v, "option.smart_wheel.hint");
                    toggle(rows, section, "portal_routes", s.portalRoutes, v -> s.portalRoutes = v);
                    toggle(rows, section, "compass", s.compass, v -> s.compass = v, "section.overlays");
                    toggle(rows, section, "coordinates", s.coordinates, v -> s.coordinates = v, "section.overlays");
                    cycle(rows, section, "player_marker", s.playerMarker, ConfigStore.PlayerMarker.values(), v -> s.playerMarker = v,
                            "section.overlays");
                    playerMarkerColor(rows, section, s);
                });
            }
            case BLOCKS -> {
                group(rows, match, "terrain", section -> {
                    toggle(rows, section, "terrain", s.terrain, v -> s.terrain = v);
                    toggle(rows, section, "night_shade", s.nightShade, v -> s.nightShade = v);
                    toggle(rows, section, "cave_floors", s.caveFloors, v -> s.caveFloors = v);
                });
                group(rows, match, "cache", section -> {
                    toggle(rows, section, "disk_cache", s.diskCache, v -> s.diskCache = v);
                    toggle(rows, section, "disk_cache_3d", s.diskCache3d, v -> s.diskCache3d = v, "option.disk_cache");
                    addCacheAction(rows, section);
                });
                group(rows, match, "terrain_performance", section -> {
                    toggle(rows, section, "cave_prefetch", s.cavePrefetch, v -> s.cavePrefetch = v);
                    toggle(rows, section, "incremental_atlas", s.incrementalAtlas, v -> s.incrementalAtlas = v);
                });
            }
            case RADAR -> {
                group(rows, match, "radar", section -> {
                    toggle(rows, section, "radar", s.radar, v -> s.radar = v);
                    slider(rows, section, "caption_opacity", "percent", 0, 100, s.captionOpacity, v -> s.captionOpacity = v);
                });
                for (RadarCategory category : RadarCategory.values()) {
                    String key = "radar." + category.name().toLowerCase(Locale.ROOT);
                    group(rows, match, key, section -> addRadarRows(rows, section, key, category, s.radarStyle(category)));
                }
            }
            case MARKERS -> {
                worldAction(rows, match, "waypoint.manage", () -> new MarkerScreens.Waypoints(this), "group.waypoints", "group.deaths");
                toggle(rows, match, "waypoints", s.waypoints, v -> s.waypoints = v, "group.waypoints");
                toggle(rows, match, "deaths", s.deaths, v -> s.deaths = v, "group.deaths");
                slider(rows, match, "marker_opacity", "percent", 0, 100, s.markerOpacity, v -> s.markerOpacity = v);
                slider(rows, match, "marker_distance_opacity", "percent", 0, 100, s.markerDistanceOpacity,
                        v -> s.markerDistanceOpacity = v);
                action(rows, match, "deaths.exclusions", () -> minecraft.gui.setScreen(new DeathExclusionsScreen(this, config)),
                        "group.deaths", "deaths.exclusions.address");
            }
            case PROFILE -> addProfileRows(rows, match, config);
        }
    }

    private void group(List<Row> rows, Search match, String key, Consumer<Search> controls) {
        int start = rows.size();
        Component title = text("group." + key);
        controls.accept(match.inGroup(title));
        if (rows.size() > start) {
            Component label = match == Search.ALL ? title : text("group.search_path", match.section(), title);
            rows.add(start, heading(label, start == 0));
        }
    }

    private void playerMarkerColor(List<Row> rows, Search match, Settings settings) {
        String key = "option.player_marker_color";
        if (!match.has(key, "option.player_marker", "section.overlays", "color_picker.hex")) return;
        rows.add(y -> {
            Component name = text(key);
            int swatchWidth = CONTROL_HEIGHT;
            int available = panelWidth - swatchWidth - 2 * GAP;
            int hexWidth = Math.max(1, Math.min(font.width("#FFFFFF") + 18, available * 2 / 3));
            int labelWidth = Math.max(1, Math.min(font.width(name), available - hexWidth));
            var colorLabel = addBody(label(name, left, y + 6, labelWidth));
            revealLongLabel(colorLabel, name);
            int swatchX = left + labelWidth + GAP;
            var config = WexSenseClient.config();
            IntConsumer applyColor = rgb -> {
                if (config.active() == settings && settings.playerMarkerColor != rgb) {
                    settings.playerMarkerColor = rgb;
                    saveDelay = 10;
                }
            };
            addBody(new ColorPickerScreen.Swatch(swatchX, y, swatchWidth,
                    () -> settings.playerMarkerColor, () -> minecraft.gui.setScreen(new ColorPickerScreen(this,
                    settings.playerMarkerColor, rgb -> {
                        applyColor.accept(rgb);
                        flushSettings();
                    }))));
            EditBox hex = addBody(ColorPickerScreen.hexField(font, swatchX + swatchWidth + GAP, y, hexWidth,
                    ColorPickerScreen.formatHex(settings.playerMarkerColor)));
            hex.setResponder(value -> {
                int rgb = ColorPickerScreen.parseHex(value);
                ColorPickerScreen.validateHexField(hex, rgb >= 0);
                if (rgb >= 0) applyColor.accept(rgb);
            });
        });
    }

    private void addCacheAction(List<Row> rows, Search match) {
        String key = "cache.clear";
        if (!match.has(key, "option.disk_cache")) return;
        var terrain = WexSenseClient.terrain();
        rows.add(y -> {
            clearCacheButton = buttonWithValue(text(key), () -> cacheSizeLabel, left, y, panelWidth,
                    () -> confirm(key, text(key + ".confirm"), CommonComponents.GUI_YES, () ->
                            terrain.clearCache().thenAccept(success -> minecraft.execute(() -> {
                                minecraft.gui.hud.getChat().addClientSystemMessage(text(success ? "cache.cleared" : "cache.clear_failed"));
                                cacheSizeRequest = null;
                                cacheSizeDelay = 0;
                                cacheBytes = success ? 0 : -1;
                                if (minecraft.gui.screen() == this) refreshBody();
                            }))));
            clearCacheButton.active = !terrain.isClearingCache();
            updateCacheButtonLabel(terrain.isClearingCache());
        });
    }

    private void updateCacheButtonLabel(boolean clearing) {
        cacheSizeLabel = clearing || cacheBytes < 0 ? null
                : text("cache.clear_size", String.format(Locale.ROOT, "%.1f", cacheBytes / 1_048_576.0));
        Component title = text(clearing ? "cache.clearing" : "cache.clear");
        Component label = cacheSizeLabel == null ? title : title.copy().append(" ").append(cacheSizeLabel);
        clearCacheButton.setMessage(label);
        revealLongLabel(clearCacheButton, label);
    }

    private void updateCacheSize() {
        if (clearCacheButton == null) return;
        var terrain = WexSenseClient.terrain();
        boolean clearing = terrain.isClearingCache();
        boolean changed = clearCacheButton.active == clearing;
        if (!clearing) {
            if (cacheSizeRequest != null && cacheSizeRequest.isDone()) {
                long measured = cacheSizeRequest.isCompletedExceptionally() ? -1 : cacheSizeRequest.getNow(-1L);
                changed |= measured != cacheBytes;
                cacheBytes = measured;
                cacheSizeRequest = null;
                cacheSizeDelay = 60;
            }
            if (cacheSizeRequest == null && cacheSizeDelay-- <= 0) cacheSizeRequest = terrain.archive().cacheSize();
        }
        clearCacheButton.active = !clearing;
        if (changed) updateCacheButtonLabel(clearing);
    }

    private void addRadarRows(List<Row> rows, Search match, String key, RadarCategory category, RadarStyle style) {
        toggle(rows, match, key + ".icons", style.icons, v -> style.icons = v);
        toggle(rows, match, key + ".names", style.names, v -> style.names = v);
        slider(rows, match, key + ".scale", "percent", RadarStyle.MIN_SCALE, RadarStyle.MAX_SCALE, style.scale, v -> style.scale = v);
        slider(rows, match, key + ".name_scale", "percent", RadarStyle.MIN_SCALE, RadarStyle.MAX_SCALE,
                style.nameScale, v -> style.nameScale = v);
        if (category.hasPortraitRounding()) {
            slider(rows, match, key + ".rounding", "percent", 0, 100, style.rounding, v -> style.rounding = v);
        }
    }

    private void action(List<Row> rows, Search match, String key, Runnable action, String... keywords) {
        if (match.has(key, keywords)) addAction(rows, text(key), action);
    }

    private void worldAction(List<Row> rows, Search match, String key, Supplier<Screen> target, String... keywords) {
        if (!match.has(key, keywords)) return;
        rows.add(y -> {
            Button action = button(text(key), left, y, panelWidth, () -> {
                if (WexSenseClient.worldScope() != null) minecraft.gui.setScreen(target.get());
            });
            action.active = WexSenseClient.worldScope() != null;
            if (!action.active) setTooltip(action, text("world.required"));
        });
    }

    private void addProfileRows(List<Row> rows, Search match, ConfigStore config) {
        int count = config.profiles().size();
        group(rows, match, "profile_select", section -> {
            if (!section.has("profile.active", "profile.previous", "profile.next")) return;
            addLabel(rows, text("profile.index", activeName(config), config.activeIndex() + 1, count));
            rows.add(y -> {
                button(text("profile.previous"), cellStart(0, 2), y, cellWidth(0, 2), () -> changeProfile(config, -1)).active = count > 1;
                button(text("profile.next"), cellStart(1, 2), y, cellWidth(1, 2), () -> changeProfile(config, 1)).active = count > 1;
            });
        });
        group(rows, match, "profile_manage", section -> {
            action(rows, section, "profile.create", () -> minecraft.gui.setScreen(new ProfileName(this, true, "")));
            action(rows, section, "profile.rename", () -> minecraft.gui.setScreen(new ProfileName(this, false, activeName(config))));
            if (section.has("profile.delete")) {
                rows.add(y -> {
                    Button delete = button(text("profile.delete"), left, y, panelWidth,
                            () -> confirmProfileAction(config, "profile.delete", config::deleteProfile, CommonComponents.GUI_YES));
                    delete.active = count > 1;
                    if (!delete.active) setTooltip(delete, text("profile.delete.last"));
                });
            }
            if (match != Search.ALL) action(rows, section, "settings.reset", () -> reset(config));
        });
    }

    private void confirmProfileAction(ConfigStore config, String key, Runnable action, Component accept) {
        Settings target = config.active();
        confirm(key, text(key + ".confirm", activeName(config)), accept, () -> {
            if (config.active() == target) action.run();
        });
    }

    private void confirm(String key, Component message, Component accept, Runnable action) {
        minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
            if (confirmed) action.run();
            minecraft.gui.setScreen(this);
        }, text(key), message, accept, CommonComponents.GUI_CANCEL) {
            @Override
            protected void setInitialFocus() {
                setInitialFocus(noButton);
            }

            @Override
            protected void repositionElements() {
                int buttonWidth = Math.max(1, Math.min(Button.DEFAULT_WIDTH, (width - 20) / 2));
                yesButton.setWidth(buttonWidth);
                noButton.setWidth(buttonWidth);
                super.repositionElements();
            }
        });
    }

    private void changeProfile(ConfigStore config, int direction) {
        flushSettings();
        config.cycle(direction);
        refreshBody();
    }

    private static String activeName(ConfigStore config) {
        return config.profiles().get(config.activeIndex()).name;
    }

    private void toggle(List<Row> rows, Search match, String key, boolean initial, Consumer<Boolean> change, String... aliases) {
        if (!match.has("option." + key, aliases)) return;
        Component name = text("option." + key);
        option(rows, name, List.of(true, false), initial,
                value -> value ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF, change);
    }

    private <E extends Enum<E>> void cycle(List<Row> rows, Search match, String key, E initial, E[] choices,
                                           Consumer<E> change, String... aliases) {
        String[] keywords = new String[choices.length + aliases.length];
        for (int i = 0; i < choices.length; i++) keywords[i] = enumKey(key, choices[i]);
        System.arraycopy(aliases, 0, keywords, choices.length, aliases.length);
        if (!match.has("option." + key, keywords)) return;
        Component name = text("option." + key);
        option(rows, name, List.of(choices), initial, value -> text(enumKey(key, value)), change);
    }

    private static String enumKey(String key, Enum<?> choice) {
        return key + "." + choice.name().toLowerCase(Locale.ROOT);
    }

    private <T> void option(List<Row> rows, Component name, List<T> values, T initial,
                            Function<T, Component> valueLabel, Consumer<T> change) {
        rows.add(y -> {
            boolean split = font.width(name) + 100 <= panelWidth;
            int controlWidth = split ? Math.min(148, panelWidth - font.width(name) - 12) : panelWidth;
            if (split) addBody(label(name, left + 4, y + 6, panelWidth - controlWidth - 8));
            addBody(new OptionButton<>(left + panelWidth - controlWidth, y, controlWidth, name, split,
                    values, initial, valueLabel, value -> {
                        change.accept(value);
                        WexSenseClient.config().saveSettings();
                        saveDelay = 0;
                    }));
        });
    }

    private final class OptionButton<T> extends Button.Plain {
        private final Component option;
        private final boolean split;
        private final List<T> values;
        private final Function<T, Component> valueLabel;
        private final Consumer<T> change;
        private int index;

        OptionButton(int x, int y, int width, Component option, boolean split, List<T> values, T value,
                     Function<T, Component> valueLabel, Consumer<T> change) {
            super(x, y, width, CONTROL_HEIGHT, Component.empty(), ignored -> { }, DEFAULT_NARRATION);
            this.option = option;
            this.split = split;
            this.values = values;
            this.valueLabel = valueLabel;
            this.change = change;
            index = Math.max(0, values.indexOf(value));
            updateLabel();
        }

        @Override
        public void onPress(InputWithModifiers input) {
            index = Math.floorMod(index + (input.hasShiftDown() ? -1 : 1), values.size());
            change.accept(values.get(index));
            updateLabel();
        }

        private void updateLabel() {
            Component value = valueLabel.apply(values.get(index));
            setMessage(split ? value : fullLabel());
            revealLongLabel(this, getMessage());
        }

        private MutableComponent fullLabel() {
            return Component.translatable("options.generic_value", option, valueLabel.apply(values.get(index)));
        }

        @Override
        protected MutableComponent createNarrationMessage() {
            return wrapDefaultNarrationMessage(fullLabel());
        }
    }

    private void slider(List<Row> rows, Search match, String key, String units, int minimum, int maximum,
                        int initial, IntConsumer change) {
        if (!match.has("option." + key)) return;
        Component name = text("option." + key);
        rows.add(y -> addBody(new NumberSlider(left, y, panelWidth, name, units, minimum, maximum, initial, value -> {
            change.accept(value);
            saveDelay = 10;
        })));
    }

    @Override
    public void tick() {
        super.tick();
        updateCacheSize();
        if (saveDelay > 0 && --saveDelay == 0) WexSenseClient.config().saveSettings();
    }

    @Override
    public void removed() {
        flushSettings();
        super.removed();
    }

    private void flushSettings() {
        if (saveDelay > 0) {
            WexSenseClient.config().saveSettings();
            saveDelay = 0;
        }
    }

    private enum Tab {
        MINIMAP("minimap"), BLOCKS("blocks"), RADAR("radar"), MARKERS("markers"), PROFILE("profile");

        private final String key;

        Tab(String key) { this.key = key; }
        Component label() { return text("section." + key); }
    }

    private record Search(String section, String group, String[] terms) {
        private static final Search ALL = new Search("", "", new String[0]);

        Search inGroup(Component title) { return terms.length == 0 ? this : new Search(section, title.getString(), terms); }

        boolean has(String name, String... keywords) {
            if (terms.length == 0) return true;
            StringBuilder description = new StringBuilder(section).append(' ').append(group).append(' ').append(text(name).getString());
            for (String key : keywords) description.append(' ').append(text(key).getString());
            String searchable = description.toString().toLowerCase(Locale.ROOT);
            for (String term : terms) if (!searchable.contains(term)) return false;
            return true;
        }
    }

    private final class NumberSlider extends AbstractSliderButton {
        private final Component label;
        private final String units;
        private final int minimum;
        private final int maximum;
        private final IntConsumer change;
        private int last;

        private NumberSlider(int x, int y, int width, Component label, String units,
                             int minimum, int maximum, int initial, IntConsumer change) {
            super(x, y, width, CONTROL_HEIGHT, label, (double) (initial - minimum) / (maximum - minimum));
            this.label = label;
            this.units = units;
            this.minimum = minimum;
            this.maximum = maximum;
            this.last = initial;
            this.change = change;
            updateMessage();
        }

        private int number() { return minimum + (int) Math.round(value * (maximum - minimum)); }

        @Override
        protected void updateMessage() { setMessage(text("units." + units, label, number())); }

        @Override
        protected void applyValue() {
            int number = number();
            if (number != last) {
                change.accept(number);
                last = number;
            }
        }
    }

    private static final class ProfileName extends MenuScreen {
        private final boolean create;
        private String name;
        private boolean rejected;
        private StringWidget error;

        private ProfileName(Screen parent, boolean create, String name) {
            super(parent, text(create ? "profile.create" : "profile.rename"));
            this.create = create;
            this.name = name;
        }

        @Override
        protected void addHeader() {
            Component label = text("profile.name");
            EditBox field = new EditBox(font, left, 36, panelWidth, CONTROL_HEIGHT, label);
            field.setMaxLength(80);
            field.setHint(label);
            field.setValue(name);
            field.setResponder(value -> {
                name = value;
                setRejected(false);
            });
            addRenderableWidget(field);
            error = addRenderableOnly(label(text("profile.name.invalid").withStyle(ChatFormatting.RED), left, 61, panelWidth));
            setRejected(rejected);
        }

        @Override
        protected int bodyTop() { return 76; }

        @Override
        protected void addRows(List<Row> rows) {
            addAction(rows, text("save"), this::save);
        }

        private void setRejected(boolean rejected) {
            this.rejected = rejected;
            if (error != null) error.visible = rejected;
        }

        private void save() {
            ConfigStore config = WexSenseClient.config();
            if (create ? config.createProfile(name) : config.renameProfile(name)) onClose();
            else setRejected(true);
        }
    }
}
