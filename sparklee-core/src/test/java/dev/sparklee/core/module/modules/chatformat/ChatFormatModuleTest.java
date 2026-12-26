package dev.sparklee.core.module.modules.chatformat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.sparklee.api.PlatformType;
import dev.sparklee.core.extension.ExtensionState;
import dev.sparklee.core.extension.ExtensionStatus;
import dev.sparklee.core.module.ModuleDefinition;
import dev.sparklee.core.module.ModuleManager;
import dev.sparklee.core.module.ModuleRegistry;
import dev.sparklee.core.testsupport.TestScheduler;
import dev.sparklee.core.text.TextService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChatFormatModuleTest {

    private static final Logger LOGGER = Logger.getLogger("SparkleeCore.test.chatformat.module");

    @TempDir
    Path dataFolder;

    private ModuleManager manager(Path featuresDir) {
        return new ModuleManager(
                LOGGER, new TestScheduler(), PlatformType.PAPER, featuresDir, "0.1.0",
                List.of(new ModuleDefinition(ChatFormatModule.ID, ChatFormatModule::new)));
    }

    private static ExtensionStatus chatFormatStatus(ModuleManager manager) {
        return manager.status().stream()
                .filter(s -> s.id().equals(ChatFormatModule.ID))
                .findFirst().orElseThrow();
    }

    @Test
    void registryDeclaresChatFormatAfterEconomy() {
        List<ModuleDefinition> definitions = ModuleRegistry.builtIns();
        List<String> ids = definitions.stream().map(ModuleDefinition::id).toList();
        assertTrue(ids.indexOf("chatformat") > ids.indexOf("economy"), ids.toString());
        assertTrue(ids.indexOf("chatformat") == ids.size() - 1, ids.toString());
        ModuleDefinition chatFormat = definitions.stream()
                .filter(definition -> definition.id().equals(ChatFormatModule.ID))
                .findFirst().orElseThrow();
        assertInstanceOf(ChatFormatModule.class, chatFormat.factory().get());
        assertEquals("chatformat", ChatFormatModule.ID);
    }

    @Test
    void failsOnlyItselfWhenTextServiceIsMissing() throws Exception {
        Path features = dataFolder.resolve("features");
        ModuleManager manager = manager(features);

        manager.enableAll();

        ExtensionStatus status = chatFormatStatus(manager);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("text service"), status.detail());
        assertEquals(0, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        assertTrue(Files.readString(features.resolve("chatformat.yml")).contains("enabled: true"));
        manager.disableAll();
    }

    @Test
    void invalidFormatFailsOnlyItself() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("chatformat.yml"), "enabled: true\nformat: \"oops\"\n");
        ModuleManager manager = manager(features);
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        manager.registerService(TextService.class, text);

        manager.enableAll();

        ExtensionStatus status = chatFormatStatus(manager);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("format"), status.detail());
        assertEquals(0, manager.enabledCount());
        assertEquals(1, manager.failedCount());
        manager.disableAll();
    }

    @Test
    void invalidPermissionFormatFailsOnlyItselfWithTheEntryReason() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("chatformat.yml"),
                "enabled: true\nformat: \"<player>: <message>\"\npermission-formats:\n"
                        + "  - permission: \"group.vip\"\n    format: \"oops\"\n");
        ModuleManager manager = manager(features);
        TextService text = new TextService(dataFolder, LOGGER, "en");
        text.load();
        manager.registerService(TextService.class, text);

        manager.enableAll();

        ExtensionStatus status = chatFormatStatus(manager);
        assertEquals(ExtensionState.FAILED, status.state());
        assertTrue(status.detail().contains("permission-formats entry 1 format"), status.detail());
        assertEquals(1, manager.failedCount());
        manager.disableAll();
    }

    @Test
    void disabledInConfigStaysOutWithoutCreatingDataFolder() throws Exception {
        Path features = dataFolder.resolve("features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("chatformat.yml"), "enabled: false\n");
        ModuleManager manager = manager(features);

        manager.enableAll();

        assertEquals(ExtensionState.DISABLED, chatFormatStatus(manager).state());
        assertEquals(0, manager.enabledCount());
        assertEquals(1, manager.disabledCount());
        assertFalse(Files.exists(features.resolve("chatformat")));
        manager.disableAll();
    }
}
