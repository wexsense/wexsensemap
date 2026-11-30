package ru.wexsense.client.gui;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import ru.wexsense.client.config.ConfigStore;

import java.util.List;

/** Per-profile server addresses where death markers are not recorded or shown. */
final class DeathExclusionsScreen extends MenuScreen {
    private static final int INPUT_Y = 34;
    private final ConfigStore config;
    private EditBox address;
    private Button add;
    private StringWidget error;
    private String input = "";
    private boolean rejected;

    DeathExclusionsScreen(Screen parent, ConfigStore config) {
        super(parent, text("deaths.exclusions"));
        this.config = config;
    }

    @Override
    protected void addHeader() {
        Component addLabel = text("deaths.exclusions.add");
        int addWidth = Math.min(font.width(addLabel) + 16, panelWidth / 2);
        Component addressLabel = text("deaths.exclusions.address");
        address = addRenderableWidget(new EditBox(font, left, INPUT_Y,
                Math.max(1, panelWidth - addWidth - GAP), CONTROL_HEIGHT, addressLabel));
        address.setMaxLength(260);
        address.setHint(addressLabel);
        address.setValue(input);
        add = headerButton(addLabel, left + panelWidth - addWidth, INPUT_Y, addWidth, this::addAddress, null);
        error = addRenderableOnly(label(text("deaths.exclusions.invalid").withStyle(ChatFormatting.RED),
                left, INPUT_Y + CONTROL_HEIGHT + GAP, panelWidth));
        address.setResponder(value -> {
            input = value;
            setRejected(false);
            add.active = !input.isBlank();
        });
        add.active = !input.isBlank();
        setRejected(rejected);
    }

    @Override
    protected int bodyTop() { return INPUT_Y + CONTROL_HEIGHT + 17; }

    @Override
    protected void addRows(List<Row> rows) {
        addParagraph(rows, text("deaths.exclusions.hint"));
        var settings = config.active();
        List<String> exclusions = settings.deathExclusions();
        if (exclusions.isEmpty()) addLabel(rows, text("deaths.exclusions.empty").withColor(SECONDARY));
        for (String entry : exclusions) {
            rows.add(y -> {
                Component message = text("deaths.exclusions.remove", entry);
                button(message, left, y, panelWidth, () -> {
                    if (settings.removeDeathExclusion(entry)) {
                        config.saveSettings();
                        refreshBody();
                    }
                });
            });
        }
    }

    private void addAddress() {
        if (!config.active().addDeathExclusion(input)) {
            setRejected(true);
            return;
        }
        config.saveSettings();
        address.setValue("");
        setInitialFocus(address);
        resetBodyScroll();
    }

    private void setRejected(boolean rejected) {
        this.rejected = rejected;
        error.visible = rejected;
        revealLongLabel(error, error.getMessage());
    }
}
