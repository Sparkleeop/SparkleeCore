package dev.sparklee.core.module;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.api.PlatformType;
import dev.sparklee.api.scheduler.SparkleeScheduler;
import dev.sparklee.core.extension.ExtensionState;
import dev.sparklee.core.extension.ExtensionStatus;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModuleManagerTest {

    @TempDir
    Path dir;

    private ModuleManager manager(List<ModuleDefinition> definitions) {
        return new ModuleManager(
                Logger.getLogger("sparklee-test"),
                new StubScheduler(),
                PlatformType.PAPER,
                dir,
                "0.1.0",
                definitions);
    }

    private static ModuleDefinition module(String id, List<String> events) {
        return new ModuleDefinition(id, () -> new SparkleeModule() {
            @Override
            public void onLoad(ModuleContext context) {
                events.add(id + ":load");
            }

            @Override
            public void onEnable(ModuleContext context) {
                events.add(id + ":enable");
            }

            @Override
            public void onDisable(ModuleContext context) {
                events.add(id + ":disable");
            }
        });
    }

    private static ExtensionStatus status(ModuleManager manager, String id) {
        return manager.status().stream()
                .filter(s -> s.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void enablesInOrderDisablesInReverseAndHandsOutContext() {
        List<String> events = new ArrayList<>();
        ModuleDefinition alpha = new ModuleDefinition("alpha", () -> new SparkleeModule() {
            @Override
            public void onLoad(ModuleContext context) {
                events.add("alpha:load");
            }

            @Override
            public void onEnable(ModuleContext context) {
                events.add("alpha:enable:" + context.service(String.class)
                        + ":" + context.service(Long.class));
                assertEquals(PlatformType.PAPER, context.platform());
                assertEquals("1.0", context.apiVersion());
                assertEquals("sparklee-test.alpha", context.logger().getName());
                assertEquals(dir.resolve("alpha"), context.dataFolder());
                assertEquals(dir.resolve("alpha.yml"), context.configFile());
                assertTrue(Files.exists(context.configFile()));
                assertTrue(Files.isDirectory(context.dataFolder()));
            }

            @Override
            public void onDisable(ModuleContext context) {
                events.add("alpha:disable");
            }
        });
        ModuleManager manager = manager(List.of(alpha, module("beta", events)));
        manager.registerService(String.class, "hello");

        manager.enableAll();

        assertEquals(
                List.of("alpha:load", "alpha:enable:hello:null", "beta:load", "beta:enable"),
                events);
        assertEquals(2, manager.enabledCount());
        assertEquals(0, manager.disabledCount());
        assertEquals(0, manager.failedCount());
        assertEquals("0.1.0", status(manager, "alpha").version());
        assertEquals(ExtensionState.ENABLED, status(manager, "alpha").state());
        assertTrue(Files.exists(dir.resolve("beta.yml")));
        assertTrue(Files.isDirectory(dir.resolve("beta")));

        manager.disableAll();

        assertEquals(
                List.of("alpha:load", "alpha:enable:hello:null", "beta:load", "beta:enable",
                        "beta:disable", "alpha:disable"),
                events);
        assertEquals(0, manager.enabledCount());
        assertEquals(2, manager.disabledCount());
        assertEquals(ExtensionState.DISABLED, status(manager, "alpha").state());
    }

    @Test
    void disabledToggleSkipsModuleWithoutInstantiatingIt() throws IOException {
        Files.writeString(dir.resolve("beta.yml"), "enabled: false\n");
        List<String> events = new ArrayList<>();
        ModuleManager manager = manager(List.of(
                module("alpha", events),
                new ModuleDefinition("beta", () -> {
                    events.add("beta:factory-called");
                    return new SparkleeModule() {
                    };
                })));

        manager.enableAll();

        assertEquals(List.of("alpha:load", "alpha:enable"), events);
        assertEquals(ExtensionState.DISABLED, status(manager, "beta").state());
        assertNull(status(manager, "beta").detail());
        assertEquals(1, manager.enabledCount());
        assertEquals(1, manager.disabledCount());
        assertEquals(0, manager.failedCount());
        assertEquals("enabled: false\n", Files.readString(dir.resolve("beta.yml")));
        assertFalse(Files.exists(dir.resolve("beta")));
    }

    @Test
    void brokenModuleFailsAloneAndOthersStillEnable() {
        List<String> events = new ArrayList<>();
        ModuleDefinition boom = new ModuleDefinition("boom", () -> new SparkleeModule() {
            @Override
            public void onEnable(ModuleContext context) {
                events.add("boom:enable");
                throw new IllegalStateException("boom");
            }

            @Override
            public void onDisable(ModuleContext context) {
                events.add("boom:disable");
            }
        });
        ModuleManager manager = manager(List.of(
                module("alpha", events), boom, module("gamma", events)));

        manager.enableAll();

        assertEquals(
                List.of("alpha:load", "alpha:enable", "boom:enable", "gamma:load", "gamma:enable"),
                events);
        ExtensionStatus boomStatus = status(manager, "boom");
        assertEquals(ExtensionState.FAILED, boomStatus.state());
        assertTrue(boomStatus.detail().contains("IllegalStateException: boom"), boomStatus.detail());
        assertEquals(ExtensionState.ENABLED, status(manager, "alpha").state());
        assertEquals(ExtensionState.ENABLED, status(manager, "gamma").state());
        assertEquals(2, manager.enabledCount());
        assertEquals(1, manager.failedCount());

        manager.disableAll();

        assertEquals(
                List.of("alpha:load", "alpha:enable", "boom:enable", "gamma:load", "gamma:enable",
                        "gamma:disable", "alpha:disable"),
                events);
    }

    @Test
    void invalidToggleFailsOnlyThatModule() throws IOException {
        Files.writeString(dir.resolve("boom.yml"), "enabled: maybe\n");
        List<String> events = new ArrayList<>();
        ModuleManager manager = manager(List.of(module("boom", events), module("alpha", events)));

        manager.enableAll();

        assertEquals(List.of("alpha:load", "alpha:enable"), events);
        ExtensionStatus boomStatus = status(manager, "boom");
        assertEquals(ExtensionState.FAILED, boomStatus.state());
        assertTrue(boomStatus.detail().contains("'enabled' must be true or false"), boomStatus.detail());
        assertEquals(ExtensionState.ENABLED, status(manager, "alpha").state());
        assertEquals(1, manager.enabledCount());
        assertEquals(1, manager.failedCount());
    }

    @Test
    void serviceRegistrationValidatesTypeAndRejectsDuplicates() {
        ModuleManager manager = manager(List.of());

        assertThrows(IllegalArgumentException.class, () -> manager.registerService(Integer.class, "text"));
        manager.registerService(String.class, "hello");
        assertEquals("hello", manager.service(String.class));
        assertNull(manager.service(Long.class));
        assertThrows(IllegalStateException.class, () -> manager.registerService(String.class, "again"));
        assertThrows(NullPointerException.class, () -> manager.registerService(null, "x"));
        assertThrows(NullPointerException.class, () -> manager.registerService(String.class, null));
    }

    @Test
    void rejectsDuplicateModuleIdsAndBadIds() {
        List<ModuleDefinition> duplicates = List.of(
                new ModuleDefinition("alpha", () -> new SparkleeModule() {
                }),
                new ModuleDefinition("alpha", () -> new SparkleeModule() {
                }));
        assertThrows(IllegalArgumentException.class, () -> manager(duplicates));

        assertThrows(IllegalArgumentException.class, () -> new ModuleDefinition("Homes", () -> new SparkleeModule() {
        }));
        assertThrows(IllegalArgumentException.class, () -> new ModuleDefinition("a.b", () -> new SparkleeModule() {
        }));
    }

    /** No scheduler work is needed by these tests; every call fails loudly. */
    private static final class StubScheduler implements SparkleeScheduler {
        @Override
        public PlatformType platform() {
            return PlatformType.PAPER;
        }

        @Override
        public void executeGlobal(Runnable task) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ScheduledTask scheduleGlobalDelayed(Runnable task, long delayTicks) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void executeAtLocation(Location location, Runnable task) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ScheduledTask scheduleAtLocationDelayed(Location location, Runnable task, long delayTicks) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean executeForEntity(Entity entity, Runnable task) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ScheduledTask scheduleForEntityDelayed(
                Entity entity, Runnable task, Runnable retired, long delayTicks) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void executeAsync(Runnable task) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ScheduledTask scheduleAsyncDelayed(Runnable task, long delay, TimeUnit unit) {
            throw new UnsupportedOperationException();
        }
    }
}
