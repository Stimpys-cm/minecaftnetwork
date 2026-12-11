package com.minecaftnetwork.survival;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;

class MenuRouterTest {

    private final List<String> shown = new ArrayList<>();
    private final Logger log = quiet();

    private MenuRouter<String, String> router(Set<String> bedrockPlayers, boolean formBreaks) {
        return new MenuRouter<>(bedrockPlayers::contains,
                (p, m) -> shown.add("cofre " + p + " " + m),
                (p, m) -> {
                    if (formBreaks) throw new IllegalStateException("Floodgate no respondió");
                    shown.add("formulario " + p + " " + m);
                }, log);
    }

    @Test
    void javaPlayerGetsTheChest() {
        assertEquals(MenuRouter.Kind.CHEST, router(Set.of("Steve"), false).open("Alex", "tienda"));
        assertEquals(List.of("cofre Alex tienda"), shown);
    }

    @Test
    void bedrockPlayerGetsTheForm() {
        assertEquals(MenuRouter.Kind.FORM, router(Set.of("Steve"), false).open("Steve", "tienda"));
        assertEquals(List.of("formulario Steve tienda"), shown);
    }

    @Test
    void withoutFloodgateEveryoneGetsTheChest() {
        MenuRouter<String, String> r = new MenuRouter<>(p -> { throw new NoClassDefFoundError("FloodgateApi"); },
                (p, m) -> shown.add("cofre " + p), (p, m) -> shown.add("formulario " + p), log);
        assertEquals(MenuRouter.Kind.CHEST, r.open("Steve", "tienda"));
        assertEquals(List.of("cofre Steve"), shown);
    }

    @Test
    void brokenFormFallsBackToTheChest() {
        assertEquals(MenuRouter.Kind.CHEST, router(Set.of("Steve"), true).open("Steve", "tienda"));
        assertEquals(List.of("cofre Steve tienda"), shown);
    }

    private static Logger quiet() {
        Logger l = Logger.getLogger("menu-router-test");
        l.setUseParentHandlers(false);
        return l;
    }
}
