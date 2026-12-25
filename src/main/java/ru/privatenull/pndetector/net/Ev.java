package ru.privatenull.pndetector.net;

public sealed interface Ev {
    record Move(long nanos, boolean hasPos, double x, double y, double z,
                boolean hasRot, float yaw, float pitch, boolean ground) implements Ev {}

    record TickEnd(long nanos) implements Ev {}

    record Attack(int entityId, long nanos) implements Ev {}

    record Sprint(boolean on) implements Ev {}

    record Release(long nanos) implements Ev {}

    record Swing() implements Ev {}

    record Dig(Action action, int x, int y, int z) implements Ev {
        public enum Action {START, ABORT, STOP}
    }

    record Place(int x, int y, int z, int face, double cx, double cy, double cz) implements Ev {}

    record Pause() implements Ev {}

    record Click(int slot, int button) implements Ev {}

    record Held() implements Ev {}

    record Use() implements Ev {}

    record Glide() implements Ev {}

    record SwapHands() implements Ev {}

    record Pong(int tick, long nanos) implements Ev {}

    record TeleportSent() implements Ev {}

    record TeleportAck() implements Ev {}

    record Velocity(int tick, double x, double y, double z, boolean explosion) implements Ev {}
}
