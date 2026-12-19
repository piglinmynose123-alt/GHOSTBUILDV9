package dev.ghostbuilds.gui;

import dev.ghostbuilds.ghost.GhostManager;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.text.Text;

import java.nio.file.Path;
import java.util.List;

public class GhostScreen extends Screen {
    private static final int PER_PAGE = 8;
    private static int page;
    private List<Path> files = List.of();

    public GhostScreen() { super(Text.literal("Ghost Builds")); }

    @Override
    protected void init() {
        files = GhostManager.listFiles();
        int pages = Math.max(1, (files.size() + PER_PAGE - 1) / PER_PAGE);
        page = Math.min(page, pages - 1);

        // ---- schematic list (left)
        int lx = 16, y = 36;
        for (int i = page * PER_PAGE; i < Math.min(files.size(), (page + 1) * PER_PAGE); i++) {
            Path p = files.get(i);
            String n = p.getFileName().toString();
            if (n.length() > 30) n = n.substring(0, 27) + "...";
            addDrawableChild(ButtonWidget.builder(Text.literal(n), b -> GhostManager.loadFile(p))
                    .dimensions(lx, y, 190, 20).build());
            y += 22;
        }
        y = 36 + PER_PAGE * 22 + 4;
        addDrawableChild(ButtonWidget.builder(Text.literal("<"), b -> { page = Math.max(0, page - 1); clearAndInit(); })
                .dimensions(lx, y, 40, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Reload folder"), b -> clearAndInit())
                .dimensions(lx + 45, y, 100, 20).build());
        int fp = pages;
        addDrawableChild(ButtonWidget.builder(Text.literal(">"), b -> { page = Math.min(fp - 1, page + 1); clearAndInit(); })
                .dimensions(lx + 150, y, 40, 20).build());

        // ---- controls (right)
        int rx = 230, ry = 36, s = 46, g = 48;
        String[] ax = {"X-", "X+", "Y-", "Y+", "Z-", "Z+"};
        for (int i = 0; i < 6; i++) {
            final int axis = i / 2, sign = (i % 2 == 0) ? -1 : 1;
            addDrawableChild(ButtonWidget.builder(Text.literal(ax[i]), b -> {
                int st = GhostManager.step * sign;
                GhostManager.move(axis == 0 ? st : 0, axis == 1 ? st : 0, axis == 2 ? st : 0);
            }).dimensions(rx + i * g, ry, s, 20).build());
        }
        ry += 24;
        addDrawableChild(ButtonWidget.builder(Text.literal("Step: " + GhostManager.step), b -> {
            GhostManager.step = GhostManager.step == 1 ? 4 : GhostManager.step == 4 ? 16 : 1;
            b.setMessage(Text.literal("Step: " + GhostManager.step));
        }).dimensions(rx, ry, 92, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Rotate 90"), b -> GhostManager.rotate())
                .dimensions(rx + 96, ry, 92, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Mirror"), b -> GhostManager.mirror())
                .dimensions(rx + 192, ry, 92, 20).build());
        ry += 24;
        addDrawableChild(ButtonWidget.builder(Text.literal("Move to me"), b -> GhostManager.toPlayer())
                .dimensions(rx, ry, 140, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Move to crosshair"), b -> GhostManager.toCrosshair())
                .dimensions(rx + 144, ry, 140, 20).build());
        ry += 28;
        addDrawableChild(ButtonWidget.builder(Text.literal("Visible: " + (GhostManager.visible ? "ON" : "OFF")), b -> {
            GhostManager.setVisible(!GhostManager.visible);
            b.setMessage(Text.literal("Visible: " + (GhostManager.visible ? "ON" : "OFF")));
        }).dimensions(rx, ry, 140, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Hide terrain: " + GhostManager.hideMode), b -> {
            var v = GhostManager.HideMode.values();
            GhostManager.setHideMode(v[(GhostManager.hideMode.ordinal() + 1) % v.length]);
            b.setMessage(Text.literal("Hide terrain: " + GhostManager.hideMode));
        }).dimensions(rx + 144, ry, 140, 20).build());
        ry += 24;
        addDrawableChild(new SliderWidget(rx, ry, 284, 20, Text.empty(), GhostManager.opacity) {
            { updateMessage(); }
            @Override protected void updateMessage() { setMessage(Text.literal("Opacity: " + (int) (value * 100) + "%")); }
            @Override protected void applyValue() { GhostManager.opacity = (float) Math.max(0.05, value); }
        });
        ry += 28;
        addDrawableChild(ButtonWidget.builder(Text.literal("Remove ghost"), b -> GhostManager.clear())
                .dimensions(rx, ry, 284, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Done"), b -> close())
                .dimensions(rx, height - 30, 284, 20).build());
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        ctx.drawCenteredTextWithShadow(textRenderer, title, width / 2, 12, 0xFFFFFFFF);
        ctx.drawTextWithShadow(textRenderer, Text.literal(GhostManager.status()), 230, 36 + 24 * 2 + 24 + 28 + 24 + 28 + 30, 0xFFAAAAAA);
        ctx.drawTextWithShadow(textRenderer, Text.literal("Put .litematic / .schem files in config/ghostbuilds/ or schematics/"),
                16, height - 18, 0xFF888888);
    }

    @Override public boolean shouldPause() { return false; }
}
