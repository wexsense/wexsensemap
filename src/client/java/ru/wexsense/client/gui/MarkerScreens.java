package ru.wexsense.client.gui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.locale.Language;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.permissions.Permissions;
import ru.wexsense.client.WexSenseClient;
import ru.wexsense.client.config.ConfigStore.DeathMark;
import ru.wexsense.client.config.ConfigStore.Marker;
import ru.wexsense.client.config.ConfigStore.Waypoint;

import java.time.Instant;
import java.time.Month;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.TextStyle;
import java.time.temporal.ChronoField;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.BooleanSupplier;

final class MarkerScreens {
    private MarkerScreens() { }

    static Screen createAt(Screen parent, BlockPos position) {
        String world = WexSenseClient.worldScope(), dimension = WexSenseClient.dimension();
        Waypoint draft = new Waypoint();
        draft.name = WexSenseClient.newWaypointName(world, dimension);
        draft.world = world;
        draft.dimension = dimension;
        draft.color = WexSenseClient.newWaypointColor();
        draft.x = position.getX();
        draft.y = position.getY();
        draft.z = position.getZ();
        return new WaypointEdit(parent, world, draft, true);
    }

    static Screen editFromMap(Minecraft client, Screen parent, Marker mark) {
        String session = WexSenseClient.worldScope();
        if (mark instanceof Waypoint waypoint) return new WaypointEdit(parent, mark.world, session, waypoint, false);
        var death = (DeathMark) mark;
        var dates = dateFormatter(client.getLanguageManager().getSelected());
        return new DeathDetails(parent, mark.world, session, death,
                Component.literal(dates.format(Instant.ofEpochMilli(death.time))), reason(death));
    }

    static boolean saved(Marker mark) {
        var config = WexSenseClient.config();
        return mark instanceof Waypoint ? config.waypoints().contains(mark) : config.deaths().contains(mark);
    }

    static Screen deleteFromMap(Minecraft client, Screen parent, Marker mark) {
        String session = WexSenseClient.worldScope();
        return deleteConfirmation(mark, () -> session != null && session.equals(WexSenseClient.worldScope()) && saved(mark),
                () -> client.gui.setScreen(parent), () -> client.gui.setScreen(parent));
    }

    private static Screen deleteConfirmation(Marker mark, BooleanSupplier allowed, Runnable confirmed, Runnable canceled) {
        boolean death = mark instanceof DeathMark;
        Component title = MenuScreen.text(death ? "deaths.delete" : "waypoint.delete");
        Component question = death ? MenuScreen.text("deaths.delete.confirm")
                : MenuScreen.text("waypoint.delete.confirm", ((Waypoint) mark).name);
        return new ConfirmScreen(answer -> {
            if (!answer || !allowed.getAsBoolean()) {
                canceled.run();
                return;
            }
            WexSenseClient.config().removeMarker(mark);
            confirmed.run();
        }, title, question);
    }

    private static ClientPacketListener teleportConnection(Minecraft client) {
        ClientPacketListener connection = client.getConnection();
        // The server filters the command tree for this player and authorizes execution.
        if (connection == null || client.player == null
                || !client.player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)
                || connection.getCommands().getRoot().getChild("tp") == null) return null;
        return connection;
    }

    static Component teleportUnavailable(Minecraft client, Marker mark) {
        if (!Objects.equals(WexSenseClient.worldScope(), mark.world)) return MenuScreen.text("waypoint.teleport.world");
        if (!Objects.equals(WexSenseClient.dimension(), mark.dimension)) return MenuScreen.text("waypoint.teleport.dimension");
        return teleportConnection(client) == null ? MenuScreen.text("waypoint.teleport.permissions") : null;
    }

    static void teleport(Minecraft client, String world, String dimension, int x, int y, int z) {
        if (!Objects.equals(WexSenseClient.worldScope(), world) || !Objects.equals(WexSenseClient.dimension(), dimension)) return;
        ClientPacketListener connection = teleportConnection(client);
        if (connection == null) return;
        connection.sendCommand("tp " + x + " " + y + " " + z);
        client.gui.setScreen(null);
    }

    private abstract static class WorldScreen extends MenuScreen {
        protected final String scope;
        private final String session;
        private boolean activeScope;
        private String dimension;
        private boolean mayTeleport;

        WorldScreen(Screen parent, Component title, String scope) {
            this(parent, title, scope, scope);
        }

        WorldScreen(Screen parent, Component title, String scope, String session) {
            super(parent, title);
            this.scope = scope;
            this.session = session;
        }

        final boolean inActiveWorld() {
            return session != null && session.equals(WexSenseClient.worldScope());
        }

        @Override
        protected final void addRows(List<Row> rows) {
            activeScope = inActiveWorld();
            dimension = WexSenseClient.dimension();
            mayTeleport = activeScope && teleportConnection(minecraft) != null;
            if (activeScope) addWorldRows(rows);
            else addLabel(rows, text("world.changed").withColor(SECONDARY));
        }

        @Override
        public void tick() {
            boolean inWorld = inActiveWorld();
            if (activeScope != inWorld) resetBodyScroll();
            else if (inWorld && (!Objects.equals(dimension, WexSenseClient.dimension())
                    || mayTeleport != (teleportConnection(minecraft) != null))) refreshBody();
            super.tick();
        }

        protected abstract void addWorldRows(List<Row> rows);

        final void addTeleport(int x, int row, int width, String targetWorld, String targetDimension, int bx, int by, int bz) {
            Button teleport = button(text("waypoint.teleport"), x, row, width, () -> {
                if (inActiveWorld() && scope.equals(targetWorld)) teleport(minecraft, targetWorld, targetDimension, bx, by, bz);
            });
            boolean sameDimension = Objects.equals(dimension, targetDimension);
            teleport.active = sameDimension && mayTeleport;
            setTooltip(teleport, text(!sameDimension ? "waypoint.teleport.dimension"
                    : !mayTeleport ? "waypoint.teleport.permissions" : "waypoint.teleport.hint"));
        }

        final void confirmDelete(Marker mark, boolean closeEditor) {
            if (!inActiveWorld() || !scope.equals(mark.world)) return;
            minecraft.gui.setScreen(deleteConfirmation(mark, () -> inActiveWorld() && scope.equals(mark.world), () -> {
                if (closeEditor) onClose();
                else minecraft.gui.setScreen(this);
            }, () -> minecraft.gui.setScreen(this)));
        }

        /** The row reserves the right edge for a compact trash button followed by teleport. */
        final int markerActionsWidth() { return Math.min(panelWidth / 3, 100) + CONTROL_HEIGHT + 2 * GAP; }

        final void markerActions(int y, Component delete, Runnable remove, String world, String dimension, int x, int by, int z) {
            int teleportWidth = Math.min(panelWidth / 3, 100);
            int teleportX = left + panelWidth - teleportWidth;
            trashButton(delete, teleportX - GAP - CONTROL_HEIGHT, y, CONTROL_HEIGHT, remove);
            addTeleport(teleportX, y, teleportWidth, world, dimension, x, by, z);
        }

        final List<DeathMark> worldDeaths() {
            return WexSenseClient.config().deaths().stream().filter(mark -> scope.equals(mark.world))
                    .sorted(Comparator.<DeathMark, Boolean>comparing(mark -> mark.pinned).reversed()
                            .thenComparing(Comparator.comparingLong((DeathMark mark) -> mark.time).reversed())).toList();
        }

        final void addDeathRows(List<Row> rows, List<DeathMark> marks) {
            if (marks.isEmpty()) {
                addLabel(rows, text("deaths.empty").withColor(SECONDARY));
                return;
            }
            DateTimeFormatter dates = dateFormatter(minecraft.getLanguageManager().getSelected());
            for (DeathMark mark : marks) {
                Component time = Component.literal(dates.format(Instant.ofEpochMilli(mark.time)));
                Component reason = reason(mark);
                rows.add(y -> {
                    Component entry = text("deaths.entry", time, reason);
                    int actions = markerActionsWidth();
                    Button details = button(markerLabel(entry, mark.enabled, mark.pinned), left, y,
                            Math.max(1, panelWidth - actions), () -> {
                                if (inActiveWorld()) minecraft.gui.setScreen(new DeathDetails(this, scope, mark, time, reason));
                            });
                    setTooltip(details, Component.empty().append(entry).append("\n")
                            .append(text("deaths.location", mark.dimension, coords(mark.x, mark.y, mark.z))));
                    markerActions(y, text("deaths.delete"), () -> confirmDelete(mark, false),
                            mark.world, mark.dimension, mark.x, mark.y, mark.z);
                });
            }
        }
    }

    static final class Waypoints extends WorldScreen {
        private static final int ACTIONS_Y = 34;
        private Button createButton;
        private Button clearButton;

        Waypoints(Screen parent) {
            super(parent, text("waypoint.manage"), WexSenseClient.worldScope());
        }

        @Override
        protected void addHeader() {
            Component create = text("waypoint.create");
            Component clear = text("waypoint.clear");
            int available = Math.max(2, panelWidth - GAP);
            int createWidth = Math.min(font.width(create) + 12, available / 2);
            int clearWidth = Math.min(font.width(clear) + 12, available - createWidth);
            int x = left + (panelWidth - createWidth - GAP - clearWidth) / 2;
            createButton = headerButton(create, x, ACTIONS_Y, createWidth, this::create, null);
            clearButton = headerButton(clear, x + createWidth + GAP, ACTIONS_Y, clearWidth, this::confirmClear, null);
            updateClearButton();
            updateCreateButton();
        }

        @Override
        protected int bodyTop() { return ACTIONS_Y + CONTROL_HEIGHT + 2 * GAP; }

        private void updateCreateButton() {
            createButton.active = inActiveWorld() && WexSenseClient.dimension() != null && minecraft.player != null;
        }

        private void updateClearButton() {
            clearButton.active = inActiveWorld() && !WexSenseClient.config().waypoints().isEmpty();
        }

        @Override
        protected void addWorldRows(List<Row> rows) {
            List<Waypoint> marks = WexSenseClient.config().waypoints().stream().filter(mark -> scope.equals(mark.world))
                    .sorted(Comparator.comparing((Waypoint mark) -> mark.pinned).reversed()).toList();
            rows.add(heading(text("group.waypoints"), true));
            for (Waypoint mark : marks) rows.add(y -> placeWaypoint(mark, y));
            if (marks.isEmpty()) addLabel(rows, text("waypoint.empty").withColor(SECONDARY));

            rows.add(heading(text("group.deaths"), false));
            if (WexSenseClient.config().active().deathMarkersExcluded(scope)) {
                addLabel(rows, text("deaths.server_excluded").withColor(SECONDARY));
                return;
            }
            List<DeathMark> deaths = worldDeaths();
            addDeathRows(rows, deaths);
            if (!deaths.isEmpty()) addAction(rows, text("deaths.clear"), this::confirmClearDeaths);
        }

        private void confirmClearDeaths() {
            if (!inActiveWorld()) return;
            minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
                if (confirmed && inActiveWorld()) WexSenseClient.config().clearDeaths(scope);
                minecraft.gui.setScreen(this);
            }, text("deaths.clear"), text("deaths.clear.confirm")));
        }

        private void confirmClear() {
            if (!inActiveWorld()) return;
            minecraft.gui.setScreen(new ConfirmScreen(confirmed -> {
                if (confirmed && inActiveWorld()) {
                    WexSenseClient.config().clearWaypoints();
                    resetBodyScroll();
                }
                minecraft.gui.setScreen(this);
            }, text("waypoint.clear"), text("waypoint.clear.confirm")));
        }

        private void create() {
            String currentDimension = WexSenseClient.dimension();
            if (!inActiveWorld() || minecraft.player == null || currentDimension == null) return;
            minecraft.gui.setScreen(createAt(this, minecraft.player.blockPosition()));
        }

        private void placeWaypoint(Waypoint mark, int y) {
            Component name = Component.literal(mark.name);
            Component display = markerLabel(name, mark.enabled, mark.pinned);
            Button edit = button(display, left, y, Math.max(1, panelWidth - markerActionsWidth()), () -> {
                if (!inActiveWorld() || !scope.equals(mark.world)) return;
                minecraft.gui.setScreen(new WaypointEdit(this, scope, mark, false));
            });
            setTooltip(edit, text("waypoint.summary", name, mark.dimension, coords(mark.x, mark.y, mark.z),
                    ColorPickerScreen.formatHex(mark.color)));
            markerActions(y, text("waypoint.delete"), () -> confirmDelete(mark, false),
                    mark.world, mark.dimension, mark.x, mark.y, mark.z);
        }

        @Override
        public void tick() {
            super.tick();
            updateCreateButton();
            updateClearButton();
            if ((!createButton.active && getFocused() == createButton) || (!clearButton.active && getFocused() == clearButton)) {
                clearFocus();
                setInitialFocus();
            }
        }
    }

    private static final class WaypointEdit extends WorldScreen {
        private final Waypoint mark;
        private final boolean create;
        private String name;
        private String x;
        private String y;
        private String z;
        private String dimension;
        private String color;
        private int previewColor;
        private boolean enabled;
        private boolean pinned;
        private Button save;

        WaypointEdit(Screen parent, String scope, Waypoint mark, boolean create) {
            this(parent, scope, scope, mark, create);
        }

        WaypointEdit(Screen parent, String scope, String session, Waypoint mark, boolean create) {
            super(parent, text(create ? "waypoint.create" : "waypoint.edit"), scope, session);
            this.mark = mark;
            this.create = create;
            this.name = mark.name;
            this.x = Integer.toString(mark.x);
            this.y = Integer.toString(mark.y);
            this.z = Integer.toString(mark.z);
            this.dimension = mark.dimension;
            this.color = ColorPickerScreen.formatHex(mark.color);
            this.previewColor = mark.color;
            this.enabled = mark.enabled;
            this.pinned = mark.pinned;
        }

        @Override
        protected void addWorldRows(List<Row> rows) {
            rows.add(row -> field("waypoint.name", left, row, panelWidth, Math.max(80, mark.name.length()), name, value -> name = value));
            rows.add(row -> {
                field("waypoint.x", cellStart(0, 3), row, cellWidth(0, 3), 11, x, value -> x = value);
                field("waypoint.y", cellStart(1, 3), row, cellWidth(1, 3), 11, y, value -> y = value);
                field("waypoint.z", cellStart(2, 3), row, cellWidth(2, 3), 11, z, value -> z = value);
            });
            rows.add(row -> field("waypoint.dimension", left, row, panelWidth, 256, dimension, value -> dimension = value));
            rows.add(this::colorField);
            rows.add(row -> addBody(CycleButton.onOffBuilder(enabled).create(left, row, panelWidth, CONTROL_HEIGHT,
                    text("waypoint.enabled"), (button, value) -> enabled = value)));
            rows.add(row -> addBody(CycleButton.onOffBuilder(pinned).create(left, row, panelWidth, CONTROL_HEIGHT,
                    text("waypoint.pin"), (button, value) -> pinned = value)));
            if (!create) addAction(rows, text("waypoint.delete"), () -> confirmDelete(mark, true));
        }

        @Override
        protected Button addFooterActions(int y, int x, int available) {
            int width = Math.min(110, available);
            save = footerButton(text("save"), x + (available - width) / 2, y, width, this::save);
            updateSaveState();
            return save;
        }

        private void colorField(int y) {
            Component label = text("waypoint.color");
            int swatchWidth = CONTROL_HEIGHT;
            int available = panelWidth - swatchWidth - GAP;
            int labelWidth = Math.min(font.width(label) + GAP, available * 2 / 3);
            int swatchX = left + labelWidth;
            addBody(label(label, left, y + 6, labelWidth - GAP));
            EditBox field = editBox(label, swatchX + swatchWidth + GAP, y, available - labelWidth, 7, color, value -> {
                color = value;
                int parsed = ColorPickerScreen.parseHex(value);
                if (parsed >= 0) previewColor = parsed;
            });
            field.setHint(text("waypoint.color.hint"));
            addBody(new ColorPickerScreen.Swatch(swatchX, y, swatchWidth, () -> previewColor, () -> {
                if (inActiveWorld()) minecraft.gui.setScreen(new ColorPickerScreen(this, previewColor, rgb ->
                        field.setValue(ColorPickerScreen.formatHex(rgb))));
            }));
            addBody(field);
        }

        private void field(String key, int x, int y, int width, int maxLength, String value, Consumer<String> change) {
            Component name = text(key);
            int labelWidth = Math.min(font.width(name) + GAP, width * 2 / 3);
            addBody(label(name, x, y + 6, labelWidth - GAP));
            addBody(editBox(name, x + labelWidth, y, width - labelWidth, maxLength, value, change));
        }

        private EditBox editBox(Component label, int x, int y, int width, int maxLength, String value, Consumer<String> change) {
            EditBox field = new EditBox(font, x, y, width, CONTROL_HEIGHT, label);
            field.setMaxLength(maxLength);
            field.setValue(value);
            field.setResponder(input -> {
                change.accept(input);
                updateSaveState();
            });
            return field;
        }

        private void updateSaveState() {
            if (save == null) return;
            String error = validationError();
            save.active = error == null;
            setTooltip(save, error == null ? null : text(error));
        }

        private String validationError() {
            if (name.isBlank()) return "waypoint.invalid.name";
            try {
                Integer.parseInt(x.strip());
                Integer.parseInt(y.strip());
                Integer.parseInt(z.strip());
            } catch (NumberFormatException invalid) {
                return "waypoint.invalid.position";
            }
            Identifier id = Identifier.tryParse(dimension.strip());
            if (id == null || id.getPath().isEmpty()) return "waypoint.invalid.dimension";
            if (ColorPickerScreen.parseHex(color) < 0) return "waypoint.invalid.color";
            return null;
        }

        private void save() {
            if (!inActiveWorld() || !scope.equals(mark.world) || validationError() != null) return;
            var config = WexSenseClient.config();
            if (!create && !config.waypoints().contains(mark)) return;
            mark.name = name.strip();
            mark.x = Integer.parseInt(x.strip());
            mark.y = Integer.parseInt(y.strip());
            mark.z = Integer.parseInt(z.strip());
            mark.dimension = Identifier.parse(dimension.strip()).toString();
            mark.color = ColorPickerScreen.parseHex(color);
            if (create) config.waypoints().add(mark);
            config.saveMarker(mark, enabled, pinned);
            onClose();
        }
    }

    private static final class DeathDetails extends WorldScreen {
        private final DeathMark mark;
        private final Component time;
        private final Component reason;
        private boolean enabled;
        private boolean pinned;

        DeathDetails(Screen parent, String scope, DeathMark mark, Component time, Component reason) {
            this(parent, scope, scope, mark, time, reason);
        }

        DeathDetails(Screen parent, String scope, String session, DeathMark mark, Component time, Component reason) {
            super(parent, text("deaths.details"), scope, session);
            this.mark = mark;
            this.time = time;
            this.reason = reason;
            this.enabled = mark.enabled;
            this.pinned = mark.pinned;
        }

        @Override
        protected void addWorldRows(List<Row> rows) {
            addParagraph(rows, text("deaths.time", time));
            addParagraph(rows, text("deaths.reason", reason));
            addParagraph(rows, text("deaths.dimension", mark.dimension));
            addParagraph(rows, text("marker.coordinates", coords(mark.x, mark.y, mark.z)));
            rows.add(row -> addBody(CycleButton.onOffBuilder(enabled).create(left, row, panelWidth, CONTROL_HEIGHT,
                    text("waypoint.enabled"), (button, value) -> enabled = value)));
            rows.add(row -> addBody(CycleButton.onOffBuilder(pinned).create(left, row, panelWidth, CONTROL_HEIGHT,
                    text("waypoint.pin"), (button, value) -> pinned = value)));
            addAction(rows, text("save"), () -> {
                if (!inActiveWorld() || !scope.equals(mark.world)) return;
                WexSenseClient.config().saveMarker(mark, enabled, pinned);
                onClose();
            });
            addAction(rows, text("deaths.delete"), () -> confirmDelete(mark, true));
        }
    }

    private static Component markerLabel(Component label, boolean enabled, boolean pinned) {
        if (!enabled) label = MenuScreen.text("waypoint.disabled", label);
        return pinned ? MenuScreen.text("waypoint.pinned", label) : label;
    }

    static DateTimeFormatter dateFormatter(String minecraftLanguage) {
        Locale locale = Locale.forLanguageTag(minecraftLanguage.replace('_', '-'));
        var months = new HashMap<Long, String>();
        for (Month month : Month.values()) {
            String name = month.getDisplayName(TextStyle.SHORT, locale);
            if (name.endsWith(".")) name = name.substring(0, name.length() - 1);
            months.put((long) month.getValue(), name);
        }
        return new DateTimeFormatterBuilder().appendPattern("dd.").appendText(ChronoField.MONTH_OF_YEAR, months)
                .appendPattern(".uuuu HH:mm").toFormatter(locale).withZone(ZoneId.systemDefault());
    }

    static Component reason(DeathMark mark) {
        if (mark.reason == null || mark.reason.isBlank()) return Component.translatable("wexsensemap.death.unknown");
        return Language.getInstance().has(mark.reason) ? Component.translatable(mark.reason) : Component.literal(mark.reason);
    }

    private static Component coords(int x, int y, int z) {
        return Component.translatable("wexsensemap.hud.coords", x, y, z);
    }
}
