package dev.sparklee.core.command;

import dev.sparklee.api.PlatformType;
import dev.sparklee.api.SparkleeApi;
import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.extension.ExtensionManager;
import dev.sparklee.core.extension.ExtensionState;
import dev.sparklee.core.extension.ExtensionStatus;
import dev.sparklee.core.module.ModuleManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

/**
 * {@code /sparklee status} - platform, Minecraft and Java versions, API
 * version, every extension's state and every built-in feature's state.
 *
 * <p>The handler only reads immutable facts and takes a synchronized
 * snapshot of extension states, so it is safe on whichever thread delivers
 * the command (console/global thread on Folia, player thread in game, main
 * thread on Paper).
 */
public final class SparkleeCommand implements CommandExecutor {

    private final PlatformType platform;
    private final ExtensionManager extensions;
    private final ModuleManager modules;

    public SparkleeCommand(SparkleeScheduler scheduler, ExtensionManager extensions, ModuleManager modules) {
        this.platform = Objects.requireNonNull(scheduler, "scheduler").platform();
        this.extensions = Objects.requireNonNull(extensions, "extensions");
        this.modules = Objects.requireNonNull(modules, "modules");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && !args[0].equalsIgnoreCase("status")) {
            sender.sendMessage("§cUsage: /" + label + " status");
            return true;
        }
        for (String line : statusLines()) {
            sender.sendMessage(line);
        }
        return true;
    }

    public List<String> statusLines() {
        List<String> lines = new ArrayList<>();
        lines.add("§aSparkleeCore §7status");
        lines.add("§fPlatform: §e" + platform.name().toLowerCase()
                + (platform == PlatformType.FOLIA ? " §7(regionised server)" : " §7(classic server)"));
        String minecraft = "unknown";
        try {
            if (Bukkit.getServer() != null && Bukkit.getMinecraftVersion() != null) {
                minecraft = Bukkit.getMinecraftVersion();
            }
        } catch (Throwable ignored) {
            // Status must never crash because a version string is unavailable.
        }
        lines.add("§fMinecraft: §e" + minecraft);
        lines.add("§fJava: §e" + System.getProperty("java.version", "unknown"));
        lines.add("§fSparklee API: §e" + SparkleeApi.VERSION);

        List<ExtensionStatus> statuses = extensions.status();
        long enabled = statuses.stream().filter(s -> s.state() == ExtensionState.ENABLED).count();
        long failed = statuses.stream().filter(s -> s.state() == ExtensionState.FAILED).count();
        lines.add("§fExtensions: §e" + enabled + " enabled§7, " + failed + " failed");
        appendRows(lines, statuses);

        List<ExtensionStatus> features = modules.status();
        long featuresEnabled = features.stream().filter(s -> s.state() == ExtensionState.ENABLED).count();
        long featuresDisabled = features.stream().filter(s -> s.state() == ExtensionState.DISABLED).count();
        long featuresFailed = features.stream().filter(s -> s.state() == ExtensionState.FAILED).count();
        lines.add("§fFeatures: §e" + featuresEnabled + " enabled§7, "
                + featuresDisabled + " disabled§7, " + featuresFailed + " failed");
        appendRows(lines, features);
        return lines;
    }

    private static void appendRows(List<String> lines, List<ExtensionStatus> statuses) {
        for (ExtensionStatus status : statuses) {
            StringBuilder line = new StringBuilder(" §7- §f")
                    .append(status.id())
                    .append(" §7v").append(status.version())
                    .append(" [").append(status.state()).append(']');
            if (status.detail() != null && !status.detail().isBlank()) {
                line.append(" §c").append(status.detail());
            }
            lines.add(line.toString());
        }
    }
}
