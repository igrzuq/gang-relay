package dev.gangrelay.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

/**
 * Ping wheel: hold the key, move the cursor toward an option, release (or click). The camera doesn't move:
 * the target block is taken when the wheel opens, and a screen frees the cursor instead of turning the view.
 */
final class PingWheelScreen extends Screen {
    private final Vec3 target;
    private int mouseX, mouseY;
    private boolean done;

    PingWheelScreen(Vec3 target) {
        super(Component.literal("Ping"));
        this.target = target;
    }

    /** 0 up, 1 right, 2 down, 3 left, -1 centre (no choice yet). */
    int choice() {
        int dx = mouseX - width / 2, dy = mouseY - height / 2;
        if (dx * dx + dy * dy < 12 * 12) return -1;
        if (Math.abs(dx) > Math.abs(dy)) return dx > 0 ? 1 : 3;
        return dy < 0 ? 0 : 2;
    }

    void pick() {
        if (done) return;
        done = true;
        int c = choice();
        onClose();
        GangRelayClient.sendPing(c < 0 ? "go" : GangRelayClient.WHEEL[c], target);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) {} // keep the game visible

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        mouseX = mx;
        mouseY = my;
        Hud.wheel(g, minecraft, choice());
    }

    /** Release of the wheel key (keyboard or mouse button) sends the ping. Polled so a quick tap works too. */
    @Override
    public void tick() {
        var key = KeyMappingHelper.getBoundKeyOf(GangRelayClient.wheelKey);
        boolean down = key.getType() == InputConstants.Type.MOUSE
                ? GLFW.glfwGetMouseButton(minecraft.getWindow().handle(), key.getValue()) == GLFW.GLFW_PRESS
                : InputConstants.isKeyDown(minecraft.getWindow(), key.getValue());
        if (!down) pick();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent ev, boolean doubleClick) {
        pick();
        return true;
    }

    @Override
    public boolean isPauseScreen() { return false; }
}
