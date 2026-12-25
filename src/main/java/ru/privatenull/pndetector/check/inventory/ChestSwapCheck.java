package ru.privatenull.pndetector.check.inventory;

import ru.privatenull.pndetector.PnDetector;
import ru.privatenull.pndetector.core.PlayerData;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

public final class ChestSwapCheck {
    private static final int CHEST = 6;

    private final PnDetector ac;
    private final PlayerData data;

    private int heldTick = -10, useTick = -10, slotTrick = -100, clickTrick = -100;
    private boolean heldBeforeUse;
    private int clickTick = -10, clickSlot = -1;
    private int glideTick = -100, takeoff = -100, lastGrace = -100;

    private Boolean elytra;
    private int changedAt = -1;
    private boolean toElytra;
    private double buffer;

    public ChestSwapCheck(PnDetector ac, PlayerData data) {
        this.ac = ac;
        this.data = data;
    }

    public void pause() {
        heldTick = useTick = clickTick = -10;
        heldBeforeUse = false;
    }

    public void held() {
        if (useTick == data.clientTick && heldBeforeUse) slotTrick = data.clientTick;
        heldTick = data.clientTick;
    }

    public void use() {
        if (glideTick >= useTick && useTick >= 0 && data.clientTick - useTick <= 2 && glideTick >= data.clientTick - 1) {
            takeoff = data.clientTick;
        }
        heldBeforeUse = heldTick == data.clientTick;
        useTick = data.clientTick;
    }

    public void glide() {
        glideTick = data.clientTick;
        if (Boolean.TRUE.equals(elytra) && data.clientTick - lastGrace >= 100) {
            lastGrace = data.clientTick;
            data.grace(12);
        }
    }

    public void click(int slot) {
        if (clickTick == data.clientTick && clickSlot != slot && (slot == CHEST || clickSlot == CHEST)) clickTrick = data.clientTick;
        clickTick = data.clientTick;
        clickSlot = slot;
    }

    public void resolve() {
        ItemStack chest = data.player.getInventory().getChestplate();
        Material type = chest == null ? Material.AIR : chest.getType();
        Boolean now = type == Material.ELYTRA ? Boolean.TRUE : type.name().endsWith("_CHESTPLATE") ? Boolean.FALSE : null;
        if (now != null && elytra != null && !now.equals(elytra)) {
            changedAt = ac.tick();
            toElytra = now;
        }
        if (now != null) elytra = now;
        if (changedAt < 0 || ac.tick() - changedAt < 4) return;
        changedAt = -1;

        String reason = null;
        double weight = 0;
        if (recent(slotTrick)) {
            reason = "слот, правая кнопка и обратно за один тик";
            weight = 1.5;
        } else if (recent(clickTrick)) {
            reason = "переложил в инвентаре за один тик";
            weight = 1.5;
        } else if (toElytra && recent(takeoff)) {
            reason = "надел, взлетел и пустил ракету за 100 мс";
            weight = 1;
        }
        slotTrick = clickTrick = takeoff = -100;
        if (reason == null) {
            buffer = Math.max(0, buffer - 1);
        } else if ((buffer += weight) >= 3) {
            buffer = 1;
            ac.flag(data, "ElytraSwap", (toElytra ? "нагрудник на элитру: " : "элитра на нагрудник: ") + reason);
        }
    }

    private boolean recent(int tick) {
        return data.clientTick - tick <= 15;
    }
}
