package com.autoprinter;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class PrinterMenuScreen extends Screen {
    private static final int COL_BG_DIM       = 0x88060911;
    private static final int COL_PANEL_BG     = 0xEE101521;
    private static final int COL_HEADER_BG    = 0xFF161D2E;
    private static final int COL_CARD_BG      = 0xFF182032;
    private static final int COL_CARD_HOVER   = 0xFF222D45;
    private static final int COL_BORDER       = 0xFF2A3650;
    private static final int COL_ACCENT       = 0xFF38BDF8;
    private static final int COL_ACCENT_DARK  = 0xFF0E7490;
    private static final int COL_GREEN        = 0xFF22C55E;
    private static final int COL_ORANGE       = 0xFFF59E0B;
    private static final int COL_TEXT_MAIN    = 0xFFF1F5F9;
    private static final int COL_TEXT_MUTED   = 0xFF94A3B8;

    private static final int PANEL_W = 380;
    private static final int PANEL_H = 250;
    private static final int ITEM_H  = 22;

    private int panelX, panelY;
    private List<Path> schematicFiles = new ArrayList<>();
    private double scrollOffset = 0;
    private int activeSlider = -1;
    private String statusNote = "";

    public PrinterMenuScreen() {
        super(Text.literal("Auto Printer"));
    }

    @Override
    protected void init() {
        panelX = (this.width - PANEL_W) / 2;
        panelY = (this.height - PANEL_H) / 2;
        refreshFiles();
    }

    private void refreshFiles() {
        if (this.client == null) return;
        try {
            Path dir = this.client.runDirectory.toPath().resolve("schematics");
            schematicFiles = LitematicReader.listSchematicFiles(dir);
            scrollOffset = 0;
        } catch (Exception e) {
            schematicFiles = List.of();
            statusNote = "Lỗi đọc thư mục schematics/";
        }
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        context.fill(0, 0, this.width, this.height, COL_BG_DIM);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        this.renderBackground(context, mouseX, mouseY, delta);

        context.fill(panelX, panelY, panelX + PANEL_W, panelY + PANEL_H, COL_PANEL_BG);
        context.fill(panelX, panelY, panelX + PANEL_W, panelY + 34, COL_HEADER_BG);
        context.fillGradient(panelX, panelY, panelX + PANEL_W, panelY + 2, COL_ACCENT, COL_ACCENT_DARK);
        context.drawBorder(panelX, panelY, PANEL_W, PANEL_H, COL_BORDER);

        String title = PrinterEngine.EASY_PLACE ? "EASY PLACE" : "AUTO PRINTER";
        context.drawText(this.textRenderer, title, panelX + 12, panelY + 13, COL_TEXT_MAIN, false);
        int badgeX = panelX + 12 + this.textRenderer.getWidth(title) + 6;
        context.fill(badgeX, panelY + 11, badgeX + 34, panelY + 23, 0xFF1E293B);
        context.drawBorder(badgeX, panelY + 11, 34, 12, COL_ACCENT_DARK);
        context.drawText(this.textRenderer, "1.21.4", badgeX + 3, panelY + 13, COL_ACCENT, false);

        boolean enabled = PrinterEngine.isEnabled();
        int pwrX = panelX + PANEL_W - 92;
        int pwrY = panelY + 7;
        int pwrW = 80;
        int pwrH = 20;
        boolean hoverPwr = inBounds(mouseX, mouseY, pwrX, pwrY, pwrW, pwrH);
        int pwrBg = enabled ? (hoverPwr ? 0xFF16A34A : COL_GREEN) : (hoverPwr ? 0xFF334155 : 0xFF1E293B);
        context.fill(pwrX, pwrY, pwrX + pwrW, pwrY + pwrH, pwrBg);
        context.drawBorder(pwrX, pwrY, pwrW, pwrH, enabled ? 0xFF4ADE80 : COL_BORDER);
        String pwrLabel = enabled ? "● ĐANG BẬT" : "○ ĐANG TẮT";
        context.drawCenteredTextWithShadow(this.textRenderer, pwrLabel, pwrX + pwrW / 2, pwrY + 6, COL_TEXT_MAIN);

        int bodyY = panelY + 40;
        renderLeftColumn(context, mouseX, mouseY, bodyY);
        context.fill(panelX + 183, bodyY, panelX + 184, panelY + PANEL_H - 18, COL_BORDER);
        renderRightColumn(context, mouseX, mouseY, bodyY);
        renderFooter(context);
    }

    private void renderLeftColumn(DrawContext context, int mouseX, int mouseY, int bodyY) {
        int leftX = panelX + 10;
        int leftW = 166;

        context.drawText(this.textRenderer, "BẢN VẼ (.litematic)", leftX, bodyY + 2, COL_TEXT_MUTED, false);

        int refX = leftX + leftW - 36;
        int refY = bodyY;
        boolean hoverRef = inBounds(mouseX, mouseY, refX, refY, 36, 13);
        context.fill(refX, refY, refX + 36, refY + 13, hoverRef ? COL_CARD_HOVER : COL_CARD_BG);
        context.drawBorder(refX, refY, 36, 13, COL_BORDER);
        context.drawCenteredTextWithShadow(this.textRenderer, "Quét", refX + 18, refY + 3, COL_ACCENT);

        int listY = bodyY + 16;
        int listH = 116;
        context.fill(leftX, listY, leftX + leftW, listY + listH, 0xFF0C101A);
        context.drawBorder(leftX, listY, leftW, listH, COL_BORDER);

        if (schematicFiles.isEmpty()) {
            context.drawCenteredTextWithShadow(this.textRenderer, "Chưa có file .litematic",
                    leftX + leftW / 2, listY + 46, COL_TEXT_MUTED);
            context.drawCenteredTextWithShadow(this.textRenderer, "Chép vào .minecraft/schematics",
                    leftX + leftW / 2, listY + 59, 0xFF64748B);
        } else {
            SchematicData current = PrinterEngine.getCurrentSchematic();
            String currentName = current != null ? current.getName() : "";

            context.enableScissor(leftX + 1, listY + 1, leftX + leftW - 1, listY + listH - 1);
            for (int i = 0; i < schematicFiles.size(); i++) {
                int iy = (int) (listY + 2 + i * ITEM_H - scrollOffset);
                if (iy + ITEM_H < listY || iy > listY + listH) continue;

                String fileName = schematicFiles.get(i).getFileName().toString();
                boolean selected = fileName.equals(currentName);
                boolean hover = inBounds(mouseX, mouseY, leftX + 2, listY + 1, leftW - 4, listH - 2)
                        && inBounds(mouseX, mouseY, leftX + 2, iy, leftW - 4, ITEM_H - 2);

                int bg = selected ? 0xFF172C42 : (hover ? COL_CARD_HOVER : COL_CARD_BG);
                context.fill(leftX + 2, iy, leftX + leftW - 2, iy + ITEM_H - 2, bg);
                if (selected) {
                    context.fill(leftX + 2, iy, leftX + 4, iy + ITEM_H - 2, COL_ACCENT);
                }

                String display = this.textRenderer.trimToWidth(fileName, leftW - 16);
                context.drawText(this.textRenderer, display, leftX + 8, iy + 6,
                        selected ? COL_ACCENT : COL_TEXT_MAIN, false);
            }
            context.disableScissor();
        }

        int infoY = bodyY + 138;
        int infoH = 27;
        context.fill(leftX, infoY, leftX + leftW, infoY + infoH, COL_CARD_BG);
        context.drawBorder(leftX, infoY, leftW, infoH, COL_BORDER);
        SchematicData active = PrinterEngine.getCurrentSchematic();
        if (active != null) {
            String dim = String.format("Cỡ: %dx%dx%d  |  %d block",
                    active.getSizeX(), active.getSizeY(), active.getSizeZ(), active.getTotalBlocks());
            context.drawText(this.textRenderer, this.textRenderer.trimToWidth(active.getName(), leftW - 10),
                    leftX + 5, infoY + 4, COL_TEXT_MAIN, false);
            context.drawText(this.textRenderer, dim, leftX + 5, infoY + 15, COL_TEXT_MUTED, false);
        } else {
            context.drawCenteredTextWithShadow(this.textRenderer, "Bấm 1 file phía trên để nạp",
                    leftX + leftW / 2, infoY + 9, COL_TEXT_MUTED);
        }

        int btnY = bodyY + 171;
        drawActionButton(context, mouseX, mouseY, leftX, btnY, 96, 20, "Neo tại chân", COL_ACCENT);
        drawActionButton(context, mouseX, mouseY, leftX + 100, btnY, 31, 20, "Y -", COL_TEXT_MAIN);
        drawActionButton(context, mouseX, mouseY, leftX + 135, btnY, 31, 20, "Y +", COL_TEXT_MAIN);
    }

    private void renderRightColumn(DrawContext context, int mouseX, int mouseY, int bodyY) {
        int rightX = panelX + 190;
        int rightW = 180;

        context.drawText(this.textRenderer, "CẤU HÌNH ĐẶT BLOCK", rightX, bodyY + 2, COL_TEXT_MUTED, false);

        drawSlider(context, rightX, bodyY + 15, rightW, "Tầm với (Reach)",
                String.format(Locale.US, "%.1f", PrinterEngine.REACH),
                (PrinterEngine.REACH - 1.5) / (6.0 - 1.5));

        drawSlider(context, rightX, bodyY + 39, rightW, "Tốc độ (Block/Tick)",
                String.valueOf(PrinterEngine.BLOCKS_PER_TICK),
                (PrinterEngine.BLOCKS_PER_TICK - 1.0) / (8.0 - 1.0));

        drawSlider(context, rightX, bodyY + 63, rightW, "Độ trễ (Tick Delay)",
                PrinterEngine.TICK_DELAY + " tick",
                PrinterEngine.TICK_DELAY / 10.0);

        drawToggleRow(context, mouseX, mouseY, rightX, bodyY + 88, rightW,
                "Easy Place (Giữ đặt)", PrinterEngine.EASY_PLACE);
        drawToggleRow(context, mouseX, mouseY, rightX, bodyY + 104, rightW,
                "Ép hướng Piston", PrinterEngine.FORCE_ORIENTATION);
        drawToggleRow(context, mouseX, mouseY, rightX, bodyY + 120, rightW,
                "Xoay góc nhìn", PrinterEngine.SEND_ROTATION);
        drawToggleRow(context, mouseX, mouseY, rightX, bodyY + 136, rightW,
                "Đặt giữa không trung", PrinterEngine.ALLOW_AIR_PLACE);
        drawToggleRow(context, mouseX, mouseY, rightX, bodyY + 152, rightW,
                "Hiện khung & ô ngắm", PrinterEngine.SHOW_VISUALS);

        int presetY = bodyY + 171;
        drawActionButton(context, mouseX, mouseY, rightX, presetY, 88, 20, "Easy Chuẩn", COL_GREEN);
        drawActionButton(context, mouseX, mouseY, rightX + 92, presetY, 88, 20, "Auto Chậm", COL_ORANGE);
    }

    private void renderFooter(DrawContext context) {
        int footY = panelY + PANEL_H - 15;
        context.fill(panelX + 1, footY - 2, panelX + PANEL_W - 1, panelY + PANEL_H - 1, 0xFF0C101A);

        String leftText;
        if (!statusNote.isEmpty()) {
            leftText = statusNote;
        } else {
            BlockPos origin = PrinterEngine.getOrigin();
            leftText = origin != null
                    ? "Gốc xây: " + origin.getX() + ", " + origin.getY() + ", " + origin.getZ()
                    : "Gốc xây: Chưa neo";
        }
        context.drawText(this.textRenderer, leftText, panelX + 10, footY + 2, COL_TEXT_MUTED, false);

        String hint = "ESC: Đóng";
        int hintW = this.textRenderer.getWidth(hint);
        context.drawText(this.textRenderer, hint, panelX + PANEL_W - hintW - 10, footY + 2, 0xFF64748B, false);
    }

    private void drawSlider(DrawContext context, int x, int y, int w, String label, String valueText, double ratio) {
        ratio = MathHelper.clamp(ratio, 0.0, 1.0);
        context.drawText(this.textRenderer, label, x, y, COL_TEXT_MAIN, false);
        int valW = this.textRenderer.getWidth(valueText);
        context.drawText(this.textRenderer, valueText, x + w - valW, y, COL_ACCENT, false);

        int barY = y + 11;
        int barH = 5;
        int fillW = (int) Math.round(w * ratio);

        context.fill(x, barY, x + w, barY + barH, 0xFF1E293B);
        if (fillW > 0) {
            context.fillGradient(x, barY, x + fillW, barY + barH, COL_ACCENT_DARK, COL_ACCENT);
        }
        int knobX = MathHelper.clamp(x + fillW - 3, x, x + w - 6);
        context.fill(knobX, barY - 2, knobX + 6, barY + barH + 2, COL_TEXT_MAIN);
    }

    private void drawToggleRow(DrawContext context, int mouseX, int mouseY, int x, int y, int w,
                               String label, boolean state) {
        boolean hover = inBounds(mouseX, mouseY, x, y, w, 15);
        if (hover) {
            context.fill(x - 2, y, x + w + 2, y + 15, 0x33222D45);
        }
        context.drawText(this.textRenderer, label, x, y + 3, COL_TEXT_MAIN, false);

        int swW = 28;
        int swH = 12;
        int swX = x + w - swW;
        int swY = y + 1;
        context.fill(swX, swY, swX + swW, swY + swH, state ? COL_ACCENT_DARK : 0xFF1E293B);
        context.drawBorder(swX, swY, swW, swH, state ? COL_ACCENT : COL_BORDER);

        int thumbX = state ? (swX + swW - 10) : (swX + 2);
        context.fill(thumbX, swY + 2, thumbX + 8, swY + swH - 2, state ? COL_TEXT_MAIN : COL_TEXT_MUTED);
    }

    private void drawActionButton(DrawContext context, int mouseX, int mouseY,
                                  int x, int y, int w, int h, String label, int accentColor) {
        boolean hover = inBounds(mouseX, mouseY, x, y, w, h);
        context.fill(x, y, x + w, y + h, hover ? COL_CARD_HOVER : COL_CARD_BG);
        context.drawBorder(x, y, w, h, hover ? accentColor : COL_BORDER);
        context.drawCenteredTextWithShadow(this.textRenderer, label, x + w / 2, y + (h - 8) / 2,
                hover ? accentColor : COL_TEXT_MAIN);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) return super.mouseClicked(mouseX, mouseY, button);
        int mx = (int) mouseX;
        int my = (int) mouseY;
        int bodyY = panelY + 40;

        if (inBounds(mx, my, panelX + PANEL_W - 92, panelY + 7, 80, 20)) {
            if (PrinterEngine.isEnabled()) {
                PrinterEngine.setEnabled(false);
                statusNote = "Đã tắt";
            } else if (PrinterEngine.getCurrentSchematic() == null) {
                statusNote = "Hãy chọn 1 file .litematic trước!";
            } else {
                if (PrinterEngine.getOrigin() == null && this.client != null && this.client.player != null) {
                    PrinterEngine.setOrigin(this.client.player.getBlockPos());
                }
                PrinterEngine.setEnabled(true);
                statusNote = PrinterEngine.EASY_PLACE ? "Đã bật Easy Place (Giữ nút đặt)" : "Đã bật Auto Printer";
            }
            playClick();
            return true;
        }

        int leftX = panelX + 10;
        int leftW = 166;
        if (inBounds(mx, my, leftX + leftW - 36, bodyY, 36, 13)) {
            refreshFiles();
            statusNote = "Tìm thấy " + schematicFiles.size() + " file .litematic";
            playClick();
            return true;
        }

        int listY = bodyY + 16;
        int listH = 116;
        if (inBounds(mx, my, leftX + 2, listY + 1, leftW - 4, listH - 2)) {
            int idx = (int) ((my - (listY + 2) + scrollOffset) / ITEM_H);
            if (idx >= 0 && idx < schematicFiles.size() && this.client != null) {
                boolean ok = PrinterEngine.loadSchematic(this.client, schematicFiles.get(idx));
                statusNote = ok ? "Đã nạp: " + schematicFiles.get(idx).getFileName() : "Lỗi đọc file schematic!";
                playClick();
                return true;
            }
        }

        int btnY = bodyY + 171;
        if (inBounds(mx, my, leftX, btnY, 96, 20)) {
            if (this.client != null && this.client.player != null) {
                PrinterEngine.setOrigin(this.client.player.getBlockPos());
                statusNote = "Đã neo gốc ngay dưới chân";
                playClick();
            }
            return true;
        }
        if (inBounds(mx, my, leftX + 100, btnY, 31, 20)) {
            nudgeY(-1);
            return true;
        }
        if (inBounds(mx, my, leftX + 135, btnY, 31, 20)) {
            nudgeY(1);
            return true;
        }

        int rightX = panelX + 190;
        int rightW = 180;
        for (int i = 0; i < 3; i++) {
            int sy = bodyY + 15 + i * 24;
            if (inBounds(mx, my, rightX, sy + 7, rightW, 14)) {
                activeSlider = i;
                updateSlider(mouseX);
                playClick();
                return true;
            }
        }

        if (inBounds(mx, my, rightX, bodyY + 88, rightW, 15)) {
            PrinterEngine.EASY_PLACE = !PrinterEngine.EASY_PLACE;
            statusNote = PrinterEngine.EASY_PLACE ? "Chế độ: Easy Place (Giữ đặt)" : "Chế độ: Auto Printer";
            playClick();
            return true;
        }
        if (inBounds(mx, my, rightX, bodyY + 104, rightW, 15)) {
            PrinterEngine.FORCE_ORIENTATION = !PrinterEngine.FORCE_ORIENTATION;
            playClick();
            return true;
        }
        if (inBounds(mx, my, rightX, bodyY + 120, rightW, 15)) {
            PrinterEngine.SEND_ROTATION = !PrinterEngine.SEND_ROTATION;
            playClick();
            return true;
        }
        if (inBounds(mx, my, rightX, bodyY + 136, rightW, 15)) {
            PrinterEngine.ALLOW_AIR_PLACE = !PrinterEngine.ALLOW_AIR_PLACE;
            playClick();
            return true;
        }
        if (inBounds(mx, my, rightX, bodyY + 152, rightW, 15)) {
            PrinterEngine.SHOW_VISUALS = !PrinterEngine.SHOW_VISUALS;
            playClick();
            return true;
        }

        int presetY = bodyY + 171;
        if (inBounds(mx, my, rightX, presetY, 88, 20)) {
            PrinterEngine.EASY_PLACE = true;
            PrinterEngine.FORCE_ORIENTATION = true;
            PrinterEngine.SEND_ROTATION = true;
            PrinterEngine.ALLOW_AIR_PLACE = false;
            PrinterEngine.REACH = 4.2;
            PrinterEngine.TICK_DELAY = 2;
            statusNote = "Đã đặt cấu hình Easy Place chuẩn";
            playClick();
            return true;
        }
        if (inBounds(mx, my, rightX + 92, presetY, 88, 20)) {
            PrinterEngine.EASY_PLACE = false;
            PrinterEngine.FORCE_ORIENTATION = true;
            PrinterEngine.SEND_ROTATION = true;
            PrinterEngine.ALLOW_AIR_PLACE = false;
            PrinterEngine.REACH = 3.8;
            PrinterEngine.BLOCKS_PER_TICK = 1;
            PrinterEngine.TICK_DELAY = 2;
            statusNote = "Đã đặt cấu hình Auto Printer chậm";
            playClick();
            return true;
        }

        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (activeSlider != -1 && button == 0) {
            updateSlider(mouseX);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0) activeSlider = -1;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        int leftX = panelX + 10;
        int listY = panelY + 56;
        int listH = 116;
        if (inBounds((int) mouseX, (int) mouseY, leftX, listY, 166, listH)) {
            double maxScroll = Math.max(0, schematicFiles.size() * ITEM_H - (listH - 4));
            scrollOffset = MathHelper.clamp(scrollOffset - verticalAmount * 16, 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount);
    }

    private void updateSlider(double mouseX) {
        int rightX = panelX + 190;
        double ratio = MathHelper.clamp((mouseX - rightX) / 180.0, 0.0, 1.0);
        if (activeSlider == 0) {
            double raw = 1.5 + ratio * (6.0 - 1.5);
            PrinterEngine.REACH = Math.round(raw * 10.0) / 10.0;
        } else if (activeSlider == 1) {
            PrinterEngine.BLOCKS_PER_TICK = 1 + (int) Math.round(ratio * 7.0);
        } else if (activeSlider == 2) {
            PrinterEngine.TICK_DELAY = (int) Math.round(ratio * 10.0);
        }
    }

    private void nudgeY(int deltaY) {
        if (PrinterEngine.getOrigin() == null && this.client != null && this.client.player != null) {
            PrinterEngine.setOrigin(this.client.player.getBlockPos());
        }
        if (PrinterEngine.getOrigin() != null) {
            PrinterEngine.setOrigin(PrinterEngine.getOrigin().up(deltaY));
            statusNote = "Đã dịch cao độ Y " + (deltaY > 0 ? "+1" : "-1");
            playClick();
        }
    }

    private void playClick() {
        if (this.client != null) {
            this.client.getSoundManager().play(
                    PositionedSoundInstance.master(SoundEvents.UI_BUTTON_CLICK.value(), 1.0F)
            );
        }
    }

    private boolean inBounds(int mx, int my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }
}
