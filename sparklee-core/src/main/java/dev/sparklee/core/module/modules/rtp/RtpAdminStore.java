package dev.sparklee.core.module.modules.rtp;

import java.util.concurrent.CompletableFuture;

/**
 * Persistence seam for the /adminrtp menu. {@link #write} saves one edited
 * destination asynchronously; {@link #refresh} rebuilds and swaps the module
 * state from disk after a successful write (called on the player's entity
 * thread).
 */
public interface RtpAdminStore {

    /** Writes the admin-editable fields of {@code updated} to {@code features/rtp.yml}. */
    CompletableFuture<Void> write(Destination updated);

    /** Re-reads config and language, validates them and swaps the active state; throws on failure. */
    void refresh() throws Exception;
}
