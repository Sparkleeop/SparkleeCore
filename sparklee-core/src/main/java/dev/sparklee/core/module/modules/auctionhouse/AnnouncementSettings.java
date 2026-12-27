package dev.sparklee.core.module.modules.auctionhouse;

/** Action-bar auction hall announcement settings. */
public record AnnouncementSettings(boolean actionBarEnabled, int throttleSeconds) {

    public static AnnouncementSettings defaults() {
        return new AnnouncementSettings(true, 5);
    }
}
