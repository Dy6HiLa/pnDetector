package ru.privatenull.pndetector.check.inventory;

import ru.privatenull.pndetector.PnDetector;
import ru.privatenull.pndetector.core.PlayerData;
import java.util.ArrayDeque;
import java.util.Iterator;

public final class TotemCheck {
    public enum Way {CLICK, BUTTON, SWAP}

    private static final int OFFHAND = 45, OFFHAND_BUTTON = 40;

    private record Click(int clientTick, int ackedTick, int slot, int button, boolean sameTickAsPrevious) {}

    private final PnDetector ac;
    private final PlayerData data;

    private final ArrayDeque<Click> clicks = new ArrayDeque<>();
    private int heldTick = -10, swapTick = -10, swapAcked = -10, trickTick = -10;
    private boolean heldBeforeSwap, paused;

    private int popTick = -1;
    private Way placed;
    private int placedAt;
    private double buffer;

    public TotemCheck(PnDetector ac, PlayerData data) {
        this.ac = ac;
        this.data = data;
    }

    public void click(int slot, int button) {
        Click last = clicks.peekLast();
        clicks.addLast(new Click(data.clientTick, data.ackedTick, slot, button,
                !paused && last != null && last.clientTick == data.clientTick && last.slot != slot));
        paused = false;
        if (clicks.size() > 10) clicks.removeFirst();
    }

    public void pause() {
        paused = true;
        heldTick = -10;
        heldBeforeSwap = false;
    }

    public void held() {
        if (swapTick == data.clientTick && heldBeforeSwap) trickTick = data.clientTick;
        heldTick = data.clientTick;
    }

    public void swap() {
        heldBeforeSwap = heldTick == data.clientTick;
        swapTick = data.clientTick;
        swapAcked = data.ackedTick;
    }

    public void popped() {
        popTick = ac.tick();
    }

    public void placed(Way way) {
        placed = way;
        placedAt = ac.tick();
    }

    public void resolve() {
        if (placed == null) return;
        Click click = placed == Way.SWAP ? null : find(placed);
        int when = placed == Way.SWAP ? swapTick : click == null ? -10 : click.clientTick;
        int acked = placed == Way.SWAP ? swapAcked : click == null ? -10 : click.ackedTick;
        if (when < 0 || when >= data.clientTick) {
            if (ac.tick() - placedAt > 40) placed = null;
            return;
        }
        String reason = null;
        double weight = 0;
        int reaction = popTick < 0 ? 99 : acked - popTick;
        if (reaction >= 0 && reaction <= 2) {
            reason = "новый тотем через " + Math.max(1, reaction) * 50 + " мс после сработавшего";
            weight = 1;
        }
        if (placed == Way.SWAP && trickTick == swapTick) {
            reason = "слот, F и обратно за один тик";
            weight = 1.5;
        } else if (placed == Way.CLICK && click.sameTickAsPrevious) {
            reason = "взял тотем и положил в левую руку за один тик";
            weight = 1.5;
        }
        placed = null;
        popTick = -1;
        if (reason == null) {
            buffer = Math.max(0, buffer - 1);
        } else if ((buffer += weight) >= 3) {
            buffer = 1;
            ac.flag(data, "AutoTotem", reason);
        }
    }

    private Click find(Way way) {
        for (Iterator<Click> it = clicks.descendingIterator(); it.hasNext(); ) {
            Click click = it.next();
            if (way == Way.CLICK ? click.slot == OFFHAND : click.button == OFFHAND_BUTTON) return click;
        }
        return null;
    }
}
