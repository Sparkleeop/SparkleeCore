package dev.sparklee.core.module.modules.kits;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/** Immutable collection of menu definitions loaded from the menus folder. */
public record KitMenus(Map<String, KitMenuDefinition> menus, String mainMenu) {

    public KitMenus {
        Objects.requireNonNull(menus, "menus");
        Objects.requireNonNull(mainMenu, "mainMenu");
        LinkedHashMap<String, KitMenuDefinition> copy = new LinkedHashMap<>();
        for (Map.Entry<String, KitMenuDefinition> entry : menus.entrySet()) {
            copy.put(entry.getKey(), Objects.requireNonNull(entry.getValue(), "menu"));
        }
        if (!copy.containsKey(mainMenu)) {
            throw new IllegalArgumentException("main menu '" + mainMenu + "' is not defined");
        }
        menus = Collections.unmodifiableMap(copy);
    }

    public Optional<KitMenuDefinition> find(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(menus.get(id.trim().toLowerCase(Locale.ROOT)));
    }

    public KitMenuDefinition main() {
        return menus.get(mainMenu);
    }

    public int size() {
        return menus.size();
    }
}
