package dev.sparklee.core.module.modules.rtp;

/** Availability of one destination for a specific viewer, shown in the main menu and its icon lore. */
public enum RtpMenuStatus {
    AVAILABLE("status.available"),
    COOLDOWN("status.cooldown"),
    LOCKED("status.locked"),
    DISABLED("status.disabled"),
    WORLD_BLOCKED("status.world-blocked");

    private final String langKey;

    RtpMenuStatus(String langKey) {
        this.langKey = langKey;
    }

    /** Language key describing this status. */
    public String langKey() {
        return langKey;
    }
}
