package com.example.autochop.gui;

import com.example.autochop.AreaSelection;
import com.example.autochop.AutoChopBot;
import com.example.autochop.AutoChopConfig;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Menu AutoChop: start/stop, fitur on/off, mode area (ikut player / terkunci), radius X/Z, kamera. */
public final class AutoChopScreen extends Screen {
    private static final int COL_W = 150;
    private static final int GAP = 4;

    private ButtonWidget startStop;
    private ButtonWidget modeBtn;
    private ButtonWidget lockBtn;
    private TextFieldWidget fieldX;
    private TextFieldWidget fieldZ;
    private int radiusHeaderY;
    private int infoY;
    private int titleY;

    public AutoChopScreen() {
        super(Text.literal("AutoChop"));
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    protected void init() {
        int full = COL_W * 2 + GAP;
        int left = width / 2 - full / 2;
        int col2 = left + COL_W + GAP;
        int mid = width / 2 - COL_W / 2;

        int step = Math.max(18, Math.min(24, (height - 40) / 13));
        int bh = step - 4;
        int total = 12 + step * 13 + 8;
        int y = Math.max(4, (height - total) / 2);

        titleY = y;
        y += 14;

        // START / STOP
        startStop = ButtonWidget.builder(startLabel(), b -> onStartStop())
                .dimensions(left, y, full, bh).build();
        addDrawableChild(startStop);
        y += step;

        // Fitur on/off
        addDrawableChild(toggle(left, y, COL_W, bh, "Auto Makan",
                () -> AutoChopConfig.autoEat, v -> AutoChopConfig.autoEat = v));
        addDrawableChild(toggle(col2, y, COL_W, bh, "Auto Tanam",
                () -> AutoChopConfig.autoPlant, v -> AutoChopConfig.autoPlant = v));
        y += step;
        addDrawableChild(toggle(left, y, COL_W, bh, "Mode Produktif",
                () -> AutoChopConfig.productive, v -> AutoChopConfig.productive = v));
        addDrawableChild(toggle(col2, y, COL_W, bh, "Hancurkan Daun",
                () -> AutoChopConfig.breakLeaves, v -> AutoChopConfig.breakLeaves = v));
        y += step;
        addDrawableChild(toggle(left, y, COL_W, bh, "Stop jika bahaya",
                () -> AutoChopConfig.safetyStop, v -> AutoChopConfig.safetyStop = v));
        ButtonWidget normal = ButtonWidget.builder(Text.literal("Tebang: Normal (vanilla)"), b -> { })
                .dimensions(col2, y, COL_W, bh).build();
        normal.active = false;
        addDrawableChild(normal);
        y += step;

        // Pillar + cangkul untuk daun
        addDrawableChild(toggle(left, y, COL_W, bh, "Pillar (tambah blok)",
                () -> AutoChopConfig.pillarEnabled, v -> AutoChopConfig.pillarEnabled = v));
        addDrawableChild(toggle(col2, y, COL_W, bh, "Cangkul untuk daun",
                () -> AutoChopConfig.hoeForLeaves, v -> AutoChopConfig.hoeForLeaves = v));
        y += step;
        addDrawableChild(new IntSlider(left, y, full, bh, "Blok pillar per putaran", 1, 6,
                AutoChopConfig.pillarBlocks, v -> AutoChopConfig.pillarBlocks = v));
        y += step;

        // Drop yang diambil (on/off per jenis)
        int qw = (full - GAP * 3) / 4;
        addDrawableChild(toggle(left, y, qw, bh, "Kayu",
                () -> AutoChopConfig.pickLogs, v -> AutoChopConfig.pickLogs = v));
        addDrawableChild(toggle(left + (qw + GAP), y, qw, bh, "Bibit",
                () -> AutoChopConfig.pickSaplings, v -> AutoChopConfig.pickSaplings = v));
        addDrawableChild(toggle(left + (qw + GAP) * 2, y, qw, bh, "Stick",
                () -> AutoChopConfig.pickSticks, v -> AutoChopConfig.pickSticks = v));
        addDrawableChild(toggle(left + (qw + GAP) * 3, y, qw, bh, "Apel",
                () -> AutoChopConfig.pickApples, v -> AutoChopConfig.pickApples = v));
        y += step;

        // Mode area + konfirmasi kunci
        modeBtn = ButtonWidget.builder(modeLabel(), b -> onMode())
                .dimensions(left, y, COL_W, bh).build();
        addDrawableChild(modeBtn);
        lockBtn = ButtonWidget.builder(lockLabel(), b -> onLock())
                .dimensions(col2, y, COL_W, bh).build();
        lockBtn.active = AutoChopConfig.lockMode;
        addDrawableChild(lockBtn);
        y += step;

        // Input radius X / Z (blok ke tiap sisi dari posisi pemain)
        radiusHeaderY = y + 2;
        y += 12;
        fieldX = radiusField(left, y, COL_W, bh, "Radius X", AutoChopConfig.radiusX,
                v -> AutoChopConfig.radiusX = v, () -> AutoChopConfig.radiusX);
        fieldZ = radiusField(col2, y, COL_W, bh, "Radius Z", AutoChopConfig.radiusZ,
                v -> AutoChopConfig.radiusZ = v, () -> AutoChopConfig.radiusZ);
        addDrawableChild(fieldX);
        addDrawableChild(fieldZ);
        y += step;

        // Kamera & makan
        addDrawableChild(new IntSlider(left, y, COL_W, bh, "Kehalusan kamera", 1, 10,
                AutoChopConfig.cameraSmooth, v -> AutoChopConfig.cameraSmooth = v));
        addDrawableChild(new IntSlider(col2, y, COL_W, bh, "Makan saat lapar <=", 1, 19,
                AutoChopConfig.eatBelowFood, v -> AutoChopConfig.eatBelowFood = v));
        y += step;

        addDrawableChild(ButtonWidget.builder(Text.literal("Tutup"), b -> close())
                .dimensions(left, y, full, bh).build());
        y += step;
        infoY = y;
    }

    private Text startLabel() {
        return AutoChopBot.INSTANCE.isEnabled()
                ? Text.literal("STOP").formatted(Formatting.RED, Formatting.BOLD)
                : Text.literal("START").formatted(Formatting.GREEN, Formatting.BOLD);
    }

    private Text modeLabel() {
        return AutoChopConfig.lockMode
                ? Text.literal("Mode: Area TERKUNCI").formatted(Formatting.GOLD)
                : Text.literal("Mode: Ikuti Player").formatted(Formatting.AQUA);
    }

    private Text lockLabel() {
        return AutoChopBot.INSTANCE.isAreaLocked()
                ? Text.literal("Lepas kunci area")
                : Text.literal("Konfirmasi & kunci area");
    }

    private void onMode() {
        AutoChopConfig.lockMode = !AutoChopConfig.lockMode;
        modeBtn.setMessage(modeLabel());
        lockBtn.active = AutoChopConfig.lockMode;
    }

    /** Konfirmasi: kunci area di posisi player sekarang (radius dari kolom X/Z), atau lepas kunci. */
    private void onLock() {
        AutoChopBot bot = AutoChopBot.INSTANCE;
        if (bot.isAreaLocked()) {
            bot.unlockArea(client);
        } else {
            bot.lockArea(client);
        }
        lockBtn.setMessage(lockLabel());
    }

    private TextFieldWidget radiusField(int x, int y, int w, int h, String name, int value,
                                        IntConsumer set, java.util.function.IntSupplier get) {
        TextFieldWidget f = new TextFieldWidget(textRenderer, x, y, w, h, Text.literal(name));
        f.setMaxLength(3);
        f.setText(String.valueOf(value));
        f.setTextPredicate(t -> t.isEmpty() || t.matches("\\d{1,3}"));
        f.setChangedListener(t -> {
            if (t.isEmpty()) return;
            try {
                set.accept(Math.max(1, Math.min(AutoChopConfig.MAX_RADIUS, Integer.parseInt(t))));
            } catch (NumberFormatException ignored) {
                // diabaikan: predicate sudah membatasi angka
            }
        });
        return f;
    }

    private void onStartStop() {
        AutoChopBot bot = AutoChopBot.INSTANCE;
        AutoChopConfig.save();
        if (bot.isEnabled()) {
            bot.stop(client, "Dimatikan dari menu", true);
            startStop.setMessage(startLabel());
        } else {
            client.setScreen(null);
            bot.start(client);
        }
    }

    private ButtonWidget toggle(int x, int y, int w, int h, String name,
                                BooleanSupplier get, Consumer<Boolean> set) {
        final ButtonWidget[] ref = new ButtonWidget[1];
        ref[0] = ButtonWidget.builder(toggleText(name, get.getAsBoolean()), b -> {
            boolean now = !get.getAsBoolean();
            set.accept(now);
            ref[0].setMessage(toggleText(name, now));
        }).dimensions(x, y, w, h).build();
        return ref[0];
    }

    private static Text toggleText(String name, boolean on) {
        return Text.literal(name + ": ")
                .append(Text.literal(on ? "ON" : "OFF").formatted(on ? Formatting.GREEN : Formatting.RED));
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, Text.literal("AutoChop"),
                width / 2, titleY, 0xFFFFFFFF);
        context.drawCenteredTextWithShadow(textRenderer,
                Text.literal("Radius X dan Z (blok, maks " + AutoChopConfig.MAX_RADIUS
                        + ") ke tiap sisi dari posisimu"),
                width / 2, radiusHeaderY, 0xFFFFD866);
        AutoChopBot bot = AutoChopBot.INSTANCE;
        String info;
        if (AutoChopConfig.lockMode) {
            info = bot.isAreaLocked()
                    ? "Terkunci: " + bot.lockedArea().describe()
                    : "Belum dikunci: klik Konfirmasi (atau START akan mengunci di posisi sekarang)";
        } else {
            info = "Area ikut posisi player. Tinggi -" + AreaSelection.BELOW + " s/d +" + AreaSelection.ABOVE;
        }
        context.drawCenteredTextWithShadow(textRenderer, Text.literal(info),
                width / 2, infoY, 0xFFAAAAAA);
        context.drawCenteredTextWithShadow(textRenderer,
                Text.literal("Ambil drop: Kayu / Bibit / Stick / Apel (on = diambil). R = start/stop, END = panic"),
                width / 2, infoY + 11, 0xFF888888);
    }

    @Override
    public void removed() {
        AutoChopConfig.save();
    }

    // ---------------------------------------------------------------- slider

    private static final class IntSlider extends SliderWidget {
        private final String label;
        private final int min;
        private final int max;
        private final IntConsumer onChange;

        IntSlider(int x, int y, int w, int h, String label, int min, int max, int value, IntConsumer onChange) {
            super(x, y, w, h, Text.empty(), (value - min) / (double) (max - min));
            this.label = label;
            this.min = min;
            this.max = max;
            this.onChange = onChange;
            updateMessage();
        }

        private int current() {
            return min + (int) Math.round(value * (max - min));
        }

        @Override
        protected void updateMessage() {
            setMessage(Text.literal(label + ": " + current()));
        }

        @Override
        protected void applyValue() {
            onChange.accept(current());
        }
    }
}
