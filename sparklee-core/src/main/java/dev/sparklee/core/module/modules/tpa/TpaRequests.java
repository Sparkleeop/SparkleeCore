package dev.sparklee.core.module.modules.tpa;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * In-memory pending teleport requests. A player has at most one outgoing
 * request at a time; a target may have several incoming requests from
 * different players. Requests expire after the configured timeout.
 *
 * <p>All access is synchronized so concurrent player entity threads can use
 * it safely. No Bukkit types are involved, which keeps it unit-testable.
 */
public final class TpaRequests {

    public enum Direction {
        /** {@code /tpa}: the requester teleports to the target. */
        TO_TARGET,
        /** {@code /tpahere}: the target teleports to the requester. */
        TO_REQUESTER
    }

    public record Request(
            UUID requester,
            String requesterName,
            UUID target,
            String targetName,
            Direction direction,
            long createdAt) {

        public Request {
            Objects.requireNonNull(requester, "requester");
            Objects.requireNonNull(requesterName, "requesterName");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(targetName, "targetName");
            Objects.requireNonNull(direction, "direction");
            if (requester.equals(target)) {
                throw new IllegalArgumentException("a teleport request needs two different players");
            }
        }

        public boolean expiredAt(long now, long timeoutMillis) {
            return now - createdAt >= timeoutMillis;
        }
    }

    private final Map<UUID, Request> outgoing = new HashMap<>();

    /**
     * Stores a new outgoing request from {@code requester}, replacing any
     * earlier request that player had pending.
     */
    public synchronized Request create(UUID requester, String requesterName, UUID target, String targetName,
            Direction direction, long now) {
        Request request = new Request(requester, requesterName, target, targetName, direction, now);
        outgoing.put(requester, request);
        return request;
    }

    /**
     * Takes the newest incoming request for {@code target}, optionally only
     * from {@code requesterFilter}, and removes it so it cannot be used twice.
     */
    public synchronized Optional<Request> accept(UUID target, UUID requesterFilter, long now, long timeoutMillis) {
        return takeIncoming(target, requesterFilter, now, timeoutMillis);
    }

    /** Removes the newest incoming request for {@code target} without running it. */
    public synchronized Optional<Request> deny(UUID target, UUID requesterFilter, long now, long timeoutMillis) {
        return takeIncoming(target, requesterFilter, now, timeoutMillis);
    }

    /**
     * Removes the outgoing request of {@code requester}, optionally only when
     * it goes to {@code targetFilter}.
     */
    public synchronized Optional<Request> cancel(UUID requester, UUID targetFilter, long now, long timeoutMillis) {
        purge(now, timeoutMillis);
        Request request = outgoing.get(requester);
        if (request == null || (targetFilter != null && !request.target().equals(targetFilter))) {
            return Optional.empty();
        }
        outgoing.remove(requester);
        return Optional.of(request);
    }

    /** Drops expired requests; returns how many were removed. */
    public synchronized int purge(long now, long timeoutMillis) {
        int removed = 0;
        Iterator<Request> iterator = outgoing.values().iterator();
        while (iterator.hasNext()) {
            if (iterator.next().expiredAt(now, timeoutMillis)) {
                iterator.remove();
                removed++;
            }
        }
        return removed;
    }

    /** Number of pending (possibly expired-but-not-yet-purged) requests. */
    public synchronized int size() {
        return outgoing.size();
    }

    public synchronized void clear() {
        outgoing.clear();
    }

    private Optional<Request> takeIncoming(UUID target, UUID requesterFilter, long now, long timeoutMillis) {
        purge(now, timeoutMillis);
        Request chosen = null;
        for (Request request : outgoing.values()) {
            if (!request.target().equals(target)) {
                continue;
            }
            if (requesterFilter != null && !request.requester().equals(requesterFilter)) {
                continue;
            }
            if (chosen == null || request.createdAt() >= chosen.createdAt()) {
                chosen = request;
            }
        }
        if (chosen == null) {
            return Optional.empty();
        }
        outgoing.remove(chosen.requester());
        return Optional.of(chosen);
    }
}
