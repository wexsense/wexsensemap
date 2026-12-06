package ru.wexsense.client.gui;

import org.lwjgl.glfw.GLFW;
import net.minecraft.client.gui.ComponentPath;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractContainerWidget;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.navigation.FocusNavigationEvent;
import net.minecraft.client.gui.navigation.ScreenDirection;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import com.mojang.blaze3d.platform.InputConstants;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Fixed header and footer surrounding a clipped, scrollable body of vanilla widgets. */
abstract class MenuScreen extends Screen {
    static final int ROW_HEIGHT = 24;
    static final int CONTROL_HEIGHT = 20;
    static final int GAP = 4;
    static final int SECONDARY = 0xFFA0A0A0;

    protected final Screen parent;
    protected int left;
    protected int panelWidth;
    private Body body;
    private Button backButton;
    private boolean refresh;
    private boolean resetScroll;
    private boolean scrollbarDragging;
    private boolean initializingFocus;

    private int footerY() { return height - CONTROL_HEIGHT - 10; }

    protected MenuScreen(Screen parent, Component title) {
        super(title);
        this.parent = parent;
    }

    static MutableComponent text(String key, Object... args) {
        return Component.translatable("wexsensemap.gui." + key, args);
    }

    @Override
    protected final void init() {
        double scroll = body == null ? 0 : body.scrollAmount();
        panelWidth = Math.max(1, Math.min(468, width - 24));
        left = (width - panelWidth) / 2;
        setDragging(false);
        scrollbarDragging = false;
        addHeader();
        int top = bodyTop();
        body = addRenderableWidget(new Body(left, top, panelWidth + GAP + Body.SCROLLBAR_WIDTH,
                Math.max(0, footerY() - GAP - top)));
        backButton = addFooterActions(footerY(), left, panelWidth);
        populate(scroll);
    }

    protected void addHeader() { }

    protected int bodyTop() { return 35; }

    protected abstract void addRows(List<Row> rows);

    /** Rebuild controls after the current event; keep the viewport for same-list updates. */
    protected final void refreshBody() { refresh = true; }

    /** Start at the top when the rows represent a different list. */
    protected final void resetBodyScroll() {
        resetScroll = true;
        refreshBody();
    }

    private void populate(double scroll) {
        AbstractWidget focused = body.getFocused() instanceof AbstractWidget widget ? widget : null;
        int focusedIndex = body.widgets.indexOf(focused);
        if (focused != null) {
            clearFocus();
            setDragging(false);
        }
        body.setScrollAmount(0);
        body.widgets.clear();
        List<Row> rows = new ArrayList<>();
        addRows(rows);
        int y = body.getY();
        for (Row row : rows) {
            row.place(y);
            y += row.height();
        }
        body.contentHeight = Math.max(0, y - body.getY() - GAP);
        body.setScrollAmount(resetScroll ? 0 : scroll);

        if (focusedIndex >= 0) {
            AbstractWidget replacement = !resetScroll && focusedIndex < body.widgets.size() ? body.widgets.get(focusedIndex) : null;
            if (replacement == null || replacement.getClass() != focused.getClass()
                    || !replacement.getMessage().equals(focused.getMessage()) || !replacement.isActive() || !body.isInView(replacement)) {
                replacement = body.firstVisibleControl();
            }
            if (replacement == null) setInitialFocus(backButton);
            else super.changeFocus(ComponentPath.path(replacement, body, this));
        }
        refresh = resetScroll = false;
    }

    @Override
    public void tick() {
        super.tick();
        if (refresh) populate(body.scrollAmount());
    }

    @Override
    protected void setInitialFocus() {
        initializingFocus = true;
        try {
            super.setInitialFocus();
        } finally {
            initializingFocus = false;
        }
    }

    @Override
    protected void changeFocus(ComponentPath path) {
        super.changeFocus(path);
        if (!initializingFocus && getFocused() == body && body.getFocused() instanceof AbstractWidget widget) body.reveal(widget);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (super.keyPressed(event)) return true;
        if (!body.scrollable() || isDragging() || scrollbarDragging) return false;
        int step = Math.max(ROW_HEIGHT, body.getHeight() - ROW_HEIGHT);
        switch (event.key()) {
            case GLFW.GLFW_KEY_PAGE_UP -> body.scrollByUser(-step);
            case GLFW.GLFW_KEY_PAGE_DOWN -> body.scrollByUser(step);
            default -> { return false; }
        }
        return true;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (!isDragging() && body.updateScrolling(event)) {
            scrollbarDragging = true;
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (!scrollbarDragging) return super.mouseDragged(event, dx, dy);
        body.mouseDragged(event, dx, dy);
        body.clearClippedFocus();
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (!scrollbarDragging || event.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return super.mouseReleased(event);
        scrollbarDragging = false;
        body.onRelease(event);
        return true;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.centeredText(font, getTitle(), width / 2, 14, 0xffffffff);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    protected Button addFooterActions(int y, int x, int available) {
        int width = Math.min(110, available);
        return footerButton(CommonComponents.GUI_BACK, x + (available - width) / 2, y, width, this::onClose);
    }

    protected final Button footerButton(Component label, int x, int y, int width, Runnable action) {
        Button button = new MenuButton(label, x, y, width, action, null);
        button.setTabOrderGroup(2);
        return addRenderableWidget(button);
    }

    protected final Button headerButton(Component label, int x, int y, int width, Runnable action, BooleanSupplier selected) {
        return addRenderableWidget(new MenuButton(label, x, y, width, action, selected));
    }

    protected final Button headerButton(Component label, Component description, int x, int y, int width, Runnable action) {
        return addRenderableWidget(new MenuButton(label, x, y, width, action, null) {
            @Override
            protected MutableComponent createNarrationMessage() {
                return AbstractWidget.wrapDefaultNarrationMessage(description);
            }
        });
    }

    protected final <T extends AbstractWidget> T addBody(T widget) {
        widget.setTabOrderGroup(1);
        body.widgets.add(widget);
        return widget;
    }

    protected final StringWidget label(Component text, int x, int y, int width) {
        return new StringWidget(x, y, width, 9, text, font).setMaxWidth(width);
    }

    protected final Row heading(Component title, boolean first) {
        int top = first ? 2 : 7;
        var text = title.copy().withColor(0xffe0e0e0);
        return new Row() {
            @Override
            public void place(int y) {
                var heading = new StringWidget(left, y + top, panelWidth, font.lineHeight, text, font) {
                    @Override
                    public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
                        super.extractWidgetRenderState(graphics, mouseX, mouseY, delta);
                        int line = getX() + font.width(getMessage()) + 8, end = left + panelWidth;
                        if (line < end) {
                            int center = getY() + 4;
                            graphics.fill(line, center, end, center + 1, 0x50ffffff);
                        }
                    }
                }.setMaxWidth(panelWidth);
                heading.active = false;
                addBody(heading);
            }

            @Override
            public int height() { return top + font.lineHeight + 5; }
        };
    }

    protected final void addLabel(List<Row> rows, Component text) {
        rows.add(y -> {
            StringWidget label = new StringWidget(left, y + 5, panelWidth, 9, text, font) {
                @Override
                protected void updateWidgetNarration(NarrationElementOutput output) {
                    output.add(NarratedElementType.TITLE, getMessage());
                }

                @Override
                public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
                    super.extractWidgetRenderState(graphics, mouseX, mouseY, delta);
                    if (isFocused()) graphics.outline(getX(), getY() - 1, getWidth(), getHeight() + 2, 0xFFFFFFFF);
                }
            }.setMaxWidth(panelWidth);
            label.active = true;
            addBody(label);
        });
    }

    protected final void addParagraph(List<Row> rows, Component text) {
        MultiLineTextWidget paragraph = new MultiLineTextWidget(text, font) {
            @Override
            protected void updateWidgetNarration(NarrationElementOutput output) {
                output.add(NarratedElementType.TITLE, getMessage());
            }

            @Override
            public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
                super.extractWidgetRenderState(graphics, mouseX, mouseY, delta);
                if (isFocused()) graphics.outline(getX(), getY() - 1, getWidth(), getHeight() + 2, 0xFFFFFFFF);
            }
        }.setMaxWidth(panelWidth).setCentered(true);
        rows.add(new Row() {
            @Override
            public void place(int y) {
                paragraph.setX(left + (panelWidth - paragraph.getWidth()) / 2);
                paragraph.setY(y + 2);
                addBody(paragraph);
            }

            @Override
            public int height() { return Math.max(ROW_HEIGHT, paragraph.getHeight() + 4 + GAP); }
        });
    }

    protected final Button button(Component label, int x, int y, int width, Runnable action) {
        return addBody(new MenuButton(label, x, y, width, action, null));
    }

    protected final Button buttonWithValue(Component label, java.util.function.Supplier<Component> value,
                                           int x, int y, int width, Runnable action) {
        return addBody(new MenuButton(label, x, y, width, action, null) {
            @Override
            protected void extractContents(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
                Component suffix = value.get();
                if (suffix == null) {
                    super.extractContents(gui, mouseX, mouseY, delta);
                    return;
                }
                extractDefaultSprite(gui);
                int suffixWidth = font.width(suffix), right = getRight() - 8;
                if (font.width(label) + suffixWidth + 24 > getWidth()) {
                    super.extractContents(gui, mouseX, mouseY, delta);
                    return;
                }
                int center = getX() + (getWidth() - suffixWidth - 8) / 2;
                int y = getY() + (getHeight() - font.lineHeight) / 2 + 1;
                gui.centeredText(font, label, center, y, 0xffffffff);
                gui.text(font, suffix, right - suffixWidth, y, 0xffe0e0e0);
            }
        });
    }

    protected final Button trashButton(Component name, int x, int y, int width, Runnable action) {
        var button = new MenuButton(Component.empty(), x, y, width, action, null) {
            @Override
            protected MutableComponent createNarrationMessage() {
                return AbstractWidget.wrapDefaultNarrationMessage(name);
            }

            @Override
            protected void extractContents(GuiGraphicsExtractor gui, int mouseX, int mouseY, float delta) {
                extractDefaultSprite(gui);
                int x = getX() + getWidth() / 2, y = getY() + getHeight() / 2;
                int ink = isHoveredOrFocused() ? 0xffffb6b6 : 0xffe4e4e4;
                gui.fill(x - 2, y - 6, x + 2, y - 5, ink);
                gui.fill(x - 6, y - 5, x + 6, y - 4, ink);
                gui.outline(x - 4, y - 4, 8, 10, ink);
                gui.fill(x - 2, y - 2, x - 1, y + 4, ink);
                gui.fill(x + 1, y - 2, x + 2, y + 4, ink);
            }
        };
        setTooltip(button, name);
        return addBody(button);
    }

    protected final void revealLongLabel(AbstractWidget widget, Component description) {
        setTooltip(widget, font.width(description) > widget.getWidth() - 10 ? description : null);
    }

    protected final void setTooltip(AbstractWidget widget, Component description) {
        widget.setTooltip(description == null ? null : Tooltip.create(description));
    }

    protected final void addAction(List<Row> rows, Component label, Runnable action) {
        rows.add(y -> button(label, left, y, panelWidth, action));
    }

    protected final int cellStart(int index, int columns) {
        return left + index * (panelWidth + GAP) / columns;
    }

    protected final int cellWidth(int index, int columns) {
        return cellStart(index + 1, columns) - cellStart(index, columns) - GAP;
    }

    private final class Body extends AbstractContainerWidget {
        private final List<AbstractWidget> widgets = new ArrayList<>();
        private int contentHeight;

        Body(int x, int y, int width, int height) {
            super(x, y, width, height, Component.empty(), defaultSettings(0));
            setTabOrderGroup(1);
        }

        @Override
        public List<AbstractWidget> children() { return widgets; }

        @Override
        public void visitWidgets(Consumer<AbstractWidget> visitor) {
            for (AbstractWidget widget : widgets) widget.visitWidgets(visitor);
        }

        @Override
        protected int contentHeight() { return contentHeight; }

        @Override
        protected double scrollRate() { return ROW_HEIGHT; }

        @Override
        protected boolean scrollable() { return getHeight() > 0 && super.scrollable(); }

        @Override
        protected int scrollerHeight() {
            return getHeight() < 40 ? Math.max(1, getHeight() / 2) : super.scrollerHeight();
        }

        @Override
        public void setScrollAmount(double amount) {
            int previous = (int) scrollAmount();
            super.setScrollAmount(amount);
            int delta = previous - (int) scrollAmount();
            if (delta != 0) for (AbstractWidget widget : widgets) widget.setY(widget.getY() + delta);
        }

        @Override
        public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
            if (scrollY == 0 || !isMouseOver(x, y) || !scrollable()
                    || MenuScreen.this.isDragging() || scrollbarDragging) return false;
            scrollByUser(-scrollY * scrollRate());
            return true;
        }

        void scrollByUser(double pixels) {
            setScrollAmount(scrollAmount() + pixels);
            clearClippedFocus();
        }

        void clearClippedFocus() {
            if (getFocused() instanceof AbstractWidget widget && !isInView(widget)) MenuScreen.this.clearFocus();
        }

        boolean isInView(AbstractWidget widget) {
            return getHeight() > 0 && widget.getBottom() > getY() && widget.getY() < getBottom();
        }

        AbstractWidget firstVisibleControl() {
            for (AbstractWidget widget : widgets) {
                if (widget.isActive() && isInView(widget)) return widget;
            }
            return null;
        }

        void reveal(AbstractWidget widget) {
            int top = widget.getY() - getY();
            int bottom = widget.getBottom() - getBottom();
            // A tall text block cannot be fully revealed; show its start when focused offscreen.
            if (widget.getHeight() > getHeight()) {
                if (!isInView(widget)) setScrollAmount((int) scrollAmount() + top);
            } else if (top < 0 || bottom > 0) {
                setScrollAmount((int) scrollAmount() + (top < 0 ? top : bottom));
            }
        }

        @Override
        public Optional<GuiEventListener> getChildAt(double x, double y) {
            if (!isMouseOver(x, y) || x >= getX() + panelWidth) return Optional.empty();
            return super.getChildAt(x, y);
        }

        @Override
        public void setFocused(boolean focused) {
            if (!focused) {
                setFocused((GuiEventListener) null);
                setDragging(false);
            }
        }

        @Override
        public ComponentPath nextFocusPath(FocusNavigationEvent event) {
            if (getHeight() == 0) return null;
            if (initializingFocus) {
                AbstractWidget first = firstVisibleControl();
                return first == null ? null : ComponentPath.path(first, this);
            }
            // Entering from below starts at the viewport, not at the bottom of a long list.
            if (getFocused() == null && event instanceof FocusNavigationEvent.ArrowNavigation arrow
                    && (arrow.direction() == ScreenDirection.UP || arrow.direction() == ScreenDirection.DOWN)) {
                List<AbstractWidget> order = arrow.direction() == ScreenDirection.UP ? widgets.reversed() : widgets;
                for (AbstractWidget widget : order) {
                    if (!isInView(widget)) continue;
                    ComponentPath child = widget.nextFocusPath(event);
                    if (child != null) return ComponentPath.path(this, child);
                }
            }
            return super.nextFocusPath(event);
        }

        @Override
        protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            if (getHeight() == 0) return;
            graphics.enableScissor(getX(), getY(), getX() + panelWidth, getBottom());
            try {
                for (AbstractWidget widget : widgets) {
                    if (isInView(widget)) widget.extractRenderState(graphics, mouseX, mouseY, delta);
                }
            } finally {
                graphics.disableScissor();
            }
            extractScrollbar(graphics, mouseX, mouseY);
        }

        @Override
        public List<AbstractWidget> getNarratables() {
            return widgets.stream().filter(this::isInView).toList();
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) { }
    }

    private static class MenuButton extends Button.Plain {
        private final BooleanSupplier selected;

        MenuButton(Component label, int x, int y, int width, Runnable action, BooleanSupplier selected) {
            super(x, y, width, CONTROL_HEIGHT, label, ignored -> action.run(), DEFAULT_NARRATION);
            this.selected = selected;
            if (selected != null) setOverrideRenderHighlightedSprite(() -> selected.getAsBoolean() || isHoveredOrFocused());
            if (net.minecraft.client.Minecraft.getInstance().font.width(label) > width - 10) setTooltip(Tooltip.create(label));
        }

        @Override
        protected MutableComponent createNarrationMessage() {
            if (selected == null) return super.createNarrationMessage();
            var tab = Component.translatable("gui.narrate.tab", getMessage());
            return selected.getAsBoolean() ? Component.translatable("narrator.select", tab) : tab;
        }
    }

    @FunctionalInterface
    protected interface Row {
        void place(int y);

        default int height() { return ROW_HEIGHT; }
    }
}
