package com.autoprinter;

import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

public class ReachCircleRenderer {
    private static final int SEGMENTS = 72;

    public static void render(WorldRenderContext context) {
        if (!PrinterEngine.SHOW_VISUALS) return;

        MinecraftClient client = MinecraftClient.getInstance();
        ClientPlayerEntity player = client.player;
        MatrixStack matrices = context.matrixStack();
        VertexConsumerProvider consumers = context.consumers();
        if (player == null || matrices == null || consumers == null) return;

        SchematicData schematic = PrinterEngine.getCurrentSchematic();
        BlockPos origin = PrinterEngine.getOrigin();
        boolean drawBox = (schematic != null && origin != null && schematic.getTotalBlocks() > 0);
        boolean drawCircle = PrinterEngine.isEnabled() && !PrinterEngine.EASY_PLACE;
        BlockPos previewPos = (PrinterEngine.isEnabled() && PrinterEngine.EASY_PLACE)
                ? PrinterEngine.getEasyPlacePreviewPos()
                : null;

        if (!drawBox && !drawCircle && previewPos == null) return;

        Vec3d cam = context.camera().getPos();
        matrices.push();
        MatrixStack.Entry entry = matrices.peek();
        VertexConsumer lines = consumers.getBuffer(RenderLayer.getLines());

        // 1. Khung viền xanh dương bao quanh toàn bộ Schematic
        if (drawBox) {
            float x1 = (float) (origin.getX() - cam.x);
            float y1 = (float) (origin.getY() - cam.y);
            float z1 = (float) (origin.getZ() - cam.z);
            float x2 = x1 + schematic.getSizeX();
            float y2 = y1 + schematic.getSizeY();
            float z2 = z1 + schematic.getSizeZ();
            drawWireBox(lines, entry, x1, y1, z1, x2, y2, z2, 0.2f, 0.85f, 1.0f, 0.85f);
        }

        // 2. Khung chọn ô Easy Place đang ngắm (Xanh lá = đặt được, Vàng cam = thiếu đồ / sai góc)
        if (previewPos != null) {
            float x1 = (float) (previewPos.getX() - cam.x) - 0.005f;
            float y1 = (float) (previewPos.getY() - cam.y) - 0.005f;
            float z1 = (float) (previewPos.getZ() - cam.z) - 0.005f;
            float x2 = x1 + 1.01f;
            float y2 = y1 + 1.01f;
            float z2 = z1 + 1.01f;

            if (PrinterEngine.isEasyPlacePreviewReady()) {
                drawWireBox(lines, entry, x1, y1, z1, x2, y2, z2, 0.2f, 1.0f, 0.45f, 1.0f);
            } else {
                drawWireBox(lines, entry, x1, y1, z1, x2, y2, z2, 1.0f, 0.72f, 0.15f, 1.0f);
            }
        }

        // 3. Vòng tròn tầm với trắng khi bật chế độ Auto Printer
        if (drawCircle) {
            float tickDelta = context.tickCounter().getTickDelta(true);
            double cx = MathHelper.lerp(tickDelta, player.prevX, player.getX()) - cam.x;
            double cy = MathHelper.lerp(tickDelta, player.prevY, player.getY()) + 0.05 - cam.y;
            double cz = MathHelper.lerp(tickDelta, player.prevZ, player.getZ()) - cam.z;
            double radius = PrinterEngine.REACH;

            for (int i = 0; i < SEGMENTS; i++) {
                double a1 = (2.0 * Math.PI * i) / SEGMENTS;
                double a2 = (2.0 * Math.PI * (i + 1)) / SEGMENTS;
                float x1 = (float) (cx + Math.cos(a1) * radius);
                float z1 = (float) (cz + Math.sin(a1) * radius);
                float x2 = (float) (cx + Math.cos(a2) * radius);
                float z2 = (float) (cz + Math.sin(a2) * radius);
                drawLine(lines, entry, x1, (float) cy, z1, x2, (float) cy, z2, 1.0f, 1.0f, 1.0f, 0.95f);
            }
        }

        matrices.pop();
    }

    private static void drawWireBox(VertexConsumer lines, MatrixStack.Entry entry,
                                    float x1, float y1, float z1, float x2, float y2, float z2,
                                    float r, float g, float b, float a) {
        drawLine(lines, entry, x1, y1, z1, x2, y1, z1, r, g, b, a);
        drawLine(lines, entry, x2, y1, z1, x2, y1, z2, r, g, b, a);
        drawLine(lines, entry, x2, y1, z2, x1, y1, z2, r, g, b, a);
        drawLine(lines, entry, x1, y1, z2, x1, y1, z1, r, g, b, a);

        drawLine(lines, entry, x1, y2, z1, x2, y2, z1, r, g, b, a);
        drawLine(lines, entry, x2, y2, z1, x2, y2, z2, r, g, b, a);
        drawLine(lines, entry, x2, y2, z2, x1, y2, z2, r, g, b, a);
        drawLine(lines, entry, x1, y2, z2, x1, y2, z1, r, g, b, a);

        drawLine(lines, entry, x1, y1, z1, x1, y2, z1, r, g, b, a);
        drawLine(lines, entry, x2, y1, z1, x2, y2, z1, r, g, b, a);
        drawLine(lines, entry, x2, y1, z2, x2, y2, z2, r, g, b, a);
        drawLine(lines, entry, x1, y1, z2, x1, y2, z2, r, g, b, a);
    }

    private static void drawLine(VertexConsumer lines, MatrixStack.Entry entry,
                                 float x1, float y1, float z1, float x2, float y2, float z2,
                                 float r, float g, float b, float a) {
        float dx = x2 - x1;
        float dy = y2 - y1;
        float dz = z2 - z1;
        float len = MathHelper.sqrt(dx * dx + dy * dy + dz * dz);
        float nx = len > 0 ? dx / len : 0f;
        float ny = len > 0 ? dy / len : 1f;
        float nz = len > 0 ? dz / len : 0f;

        lines.vertex(entry, x1, y1, z1).color(r, g, b, a).normal(entry, nx, ny, nz);
        lines.vertex(entry, x2, y2, z2).color(r, g, b, a).normal(entry, nx, ny, nz);
    }
}
