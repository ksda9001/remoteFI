import net.norns.remotecontrol.SharedInputGate;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public class SharedInputGateTest {
    static void expect(Object actual, Object expected) {
        if (!expected.equals(actual)) throw new AssertionError("expected "+expected+", got "+actual);
    }
    public static void main(String[] args) throws Exception {
        var one = UUID.randomUUID();
        var two = UUID.randomUUID();
        var outsider = UUID.randomUUID();
        var clock = new AtomicLong();
        var gate = new SharedInputGate(Duration.ofMillis(5), clock::get);
        gate.approve(one);
        gate.approve(two);
        expect(gate.begin(outsider, 1), SharedInputGate.Decision.DENIED);
        expect(gate.begin(one, 1), SharedInputGate.Decision.ACCEPT);
        expect(gate.begin(two, 2), SharedInputGate.Decision.BUSY);
        gate.setArbitration(false);
        expect(gate.arbitration(), true);
        expect(gate.begin(two, 2), SharedInputGate.Decision.BUSY);
        gate.finish(999);
        expect(gate.arbitration(), true);
        gate.finish(1);
        expect(gate.arbitration(), false);
        expect(gate.begin(two, 2), SharedInputGate.Decision.ACCEPT);
        expect(gate.begin(one, 3), SharedInputGate.Decision.ACCEPT);
        gate.setArbitration(true);
        gate.finish(2);
        expect(gate.arbitration(), false);
        expect(gate.revoke(one), true);
        expect(gate.begin(one, 4), SharedInputGate.Decision.DENIED);
        expect(gate.isInFlight(3), true);
        gate.finish(3);
        expect(gate.arbitration(), true);
        expect(gate.begin(two, 4), SharedInputGate.Decision.ACCEPT);
        gate.approve(one);
        clock.set(5_000_000);
        expect(gate.begin(one, 5), SharedInputGate.Decision.EXPIRED);
        gate.stop();
        expect(gate.begin(two, 6), SharedInputGate.Decision.DENIED);

        var concurrent = new SharedInputGate(Duration.ofSeconds(1), () -> 0L);
        concurrent.approve(one);
        concurrent.approve(two);
        var count = new AtomicInteger();
        var start = new CountDownLatch(1);
        var ended = new CountDownLatch(2);
        for (var id : new UUID[]{one, two}) {
            new Thread(() -> {
               try {
                  start.await();
                  if (concurrent.begin(id, id.equals(one) ? 1 : 2) == SharedInputGate.Decision.ACCEPT) count.incrementAndGet();
               } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
               finally { ended.countDown(); }
            }).start();
        }
        start.countDown();
        ended.await();
        expect(count.get(), 1);
        var winner = concurrent.isInFlight(1) ? one : two;
        var survivor = winner.equals(one) ? two : one;
        expect(concurrent.revoke(winner), true);
        expect(concurrent.begin(winner, 3), SharedInputGate.Decision.DENIED);
        expect(concurrent.begin(survivor, 4), SharedInputGate.Decision.BUSY);
        concurrent.finish(winner.equals(one) ? 1 : 2);
        expect(concurrent.begin(survivor, 5), SharedInputGate.Decision.ACCEPT);
        System.out.println("PASS: authorization, handoff, contention, deferred modes, expiry, single-peer revocation");
    }
}

