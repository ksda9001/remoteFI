package net.norns.remotecontrol;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

/** Host calls finish only after Android reports completion or cancellation. */
public final class SharedInputGate {
    public enum Decision { ACCEPT, BUSY, DENIED, EXPIRED }
    private final Set<UUID> approved = new HashSet<>();
    private final LongSupplier clock;
    private final long timeoutNanos;
    private final Map<Long, Long> inFlight = new HashMap<>();
    private boolean arbitration;
    private boolean requestedArbitration;
    private boolean live = true;

    public SharedInputGate(Duration maxGesture, LongSupplier monotonicClock) {
        this(maxGesture, monotonicClock, true);
    }
    public SharedInputGate(Duration maxGesture, LongSupplier monotonicClock, boolean arbitration) {
        timeoutNanos = maxGesture.toNanos();
        if (timeoutNanos <= 0) throw new IllegalArgumentException("positive timeout required");
        clock = java.util.Objects.requireNonNull(monotonicClock);
        this.arbitration = arbitration;
        requestedArbitration = arbitration;
    }
    public synchronized boolean approve(UUID client) {
        return live && approved.add(java.util.Objects.requireNonNull(client));
    }
    public synchronized boolean revoke(UUID client) {
        return approved.remove(client);
    }
    public synchronized void setArbitration(boolean enabled) {
        requestedArbitration = enabled;
        applyModeIfIdle();
    }
    public synchronized boolean arbitration() {
        return arbitration;
    }
    public synchronized boolean requestedArbitration() {
        return requestedArbitration;
    }
    public synchronized Decision begin(UUID client, long gesture) {
        if (!live || !approved.contains(client)) return Decision.DENIED;
        long now = clock.getAsLong();
        for (long started : inFlight.values()) {
            if (now - started >= timeoutNanos) return Decision.EXPIRED;
        }
        if ((arbitration && !inFlight.isEmpty()) || inFlight.containsKey(gesture)) {
            return Decision.BUSY;
        }
        inFlight.put(gesture, now);
        return Decision.ACCEPT;
    }
    public synchronized boolean isInFlight(long gesture) {
        return inFlight.containsKey(gesture);
    }
    public synchronized void finish(long gesture) {
        inFlight.remove(gesture);
        applyModeIfIdle();
    }
    private void applyModeIfIdle() {
        if (inFlight.isEmpty()) arbitration = requestedArbitration;
    }
    public synchronized void stop() {
        live = false;
        approved.clear();
        inFlight.clear();
        applyModeIfIdle();
    }
}
