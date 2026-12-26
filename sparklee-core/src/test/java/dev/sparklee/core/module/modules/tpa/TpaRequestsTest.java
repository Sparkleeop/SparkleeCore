package dev.sparklee.core.module.modules.tpa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.core.module.modules.tpa.TpaRequests.Direction;
import dev.sparklee.core.module.modules.tpa.TpaRequests.Request;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TpaRequestsTest {

    private static final long TIMEOUT = 60_000L;

    private final TpaRequests requests = new TpaRequests();
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();
    private final UUID carol = UUID.randomUUID();

    @Test
    void targetAcceptsNewestIncomingRequest() {
        requests.create(alice, "Alice", bob, "Bob", Direction.TO_TARGET, 1_000L);
        requests.create(carol, "Carol", bob, "Bob", Direction.TO_REQUESTER, 2_000L);

        Request taken = requests.accept(bob, null, 3_000L, TIMEOUT).orElseThrow();
        assertEquals(carol, taken.requester());
        assertEquals(Direction.TO_REQUESTER, taken.direction());
        assertEquals(1, requests.size(), "only the accepted request is removed");

        Request next = requests.accept(bob, null, 3_000L, TIMEOUT).orElseThrow();
        assertEquals(alice, next.requester());
        assertTrue(requests.accept(bob, null, 3_000L, TIMEOUT).isEmpty());
    }

    @Test
    void filterAcceptsOnlyThatRequester() {
        requests.create(alice, "Alice", bob, "Bob", Direction.TO_TARGET, 1_000L);
        requests.create(carol, "Carol", bob, "Bob", Direction.TO_TARGET, 2_000L);

        assertTrue(requests.accept(bob, alice, 3_000L, TIMEOUT).map(r -> r.requester().equals(alice)).orElse(false));
        Request remaining = requests.accept(bob, null, 3_000L, TIMEOUT).orElseThrow();
        assertEquals(carol, remaining.requester());
        assertTrue(requests.accept(bob, alice, 3_000L, TIMEOUT).isEmpty());
    }

    @Test
    void denyRemovesRequestWithoutUsingIt() {
        requests.create(alice, "Alice", bob, "Bob", Direction.TO_TARGET, 1_000L);

        assertEquals(alice, requests.deny(bob, null, 2_000L, TIMEOUT).orElseThrow().requester());
        assertTrue(requests.accept(bob, null, 2_000L, TIMEOUT).isEmpty());
        assertEquals(0, requests.size());
    }

    @Test
    void newRequestFromSamePlayerReplacesOldOutgoingOne() {
        requests.create(alice, "Alice", bob, "Bob", Direction.TO_TARGET, 1_000L);
        Request newer = requests.create(alice, "Alice", carol, "Carol", Direction.TO_TARGET, 2_000L);

        assertEquals(1, requests.size());
        assertTrue(requests.accept(bob, null, 3_000L, TIMEOUT).isEmpty(), "old target lost the request");
        assertEquals(newer, requests.accept(carol, null, 3_000L, TIMEOUT).orElseThrow());
    }

    @Test
    void cancelRespectsOptionalTargetFilter() {
        requests.create(alice, "Alice", bob, "Bob", Direction.TO_TARGET, 1_000L);
        assertTrue(requests.cancel(alice, carol, 2_000L, TIMEOUT).isEmpty());
        assertEquals(1, requests.size());

        Request cancelled = requests.cancel(alice, bob, 2_000L, TIMEOUT).orElseThrow();
        assertEquals(bob, cancelled.target());
        assertTrue(requests.cancel(alice, null, 2_000L, TIMEOUT).isEmpty());
        assertEquals(0, requests.size());

        requests.create(alice, "Alice", carol, "Carol", Direction.TO_TARGET, 3_000L);
        assertTrue(requests.cancel(alice, null, 4_000L, TIMEOUT).isPresent());
    }

    @Test
    void requestsExpireAtTimeoutAndArePurged() {
        requests.create(alice, "Alice", bob, "Bob", Direction.TO_TARGET, 1_000L);
        requests.create(carol, "Carol", bob, "Bob", Direction.TO_TARGET, 5_000L);

        assertEquals(0, requests.purge(60_999L, TIMEOUT), "one millisecond before expiry is still valid");
        assertEquals(1, requests.purge(61_000L, TIMEOUT));
        assertEquals(1, requests.size());
        assertTrue(requests.accept(bob, alice, 61_000L, TIMEOUT).isEmpty(), "expired request cannot be accepted");
        assertEquals(carol, requests.accept(bob, null, 61_000L, TIMEOUT).orElseThrow().requester());
    }

    @Test
    void expiredRequestIsNotAcceptedEvenWithoutExplicitPurge() {
        requests.create(alice, "Alice", bob, "Bob", Direction.TO_TARGET, 1_000L);
        assertTrue(requests.accept(bob, null, 1_000L + TIMEOUT, TIMEOUT).isEmpty());
        assertEquals(0, requests.size());
    }

    @Test
    void clearRemovesEverythingAndSelfRequestsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> requests.create(alice, "Alice", alice, "Alice", Direction.TO_TARGET, 1_000L));
        requests.create(alice, "Alice", bob, "Bob", Direction.TO_TARGET, 1_000L);
        requests.clear();
        assertEquals(0, requests.size());
        assertTrue(requests.accept(bob, null, 2_000L, TIMEOUT).isEmpty());
        Optional<Request> none = requests.cancel(alice, null, 2_000L, TIMEOUT);
        assertTrue(none.isEmpty());
    }
}
