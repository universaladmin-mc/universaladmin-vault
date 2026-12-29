package dev.universaladmin.vault;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.universaladmin.core.PlayerRef;
import dev.universaladmin.core.UniversalAdmin;
import java.lang.reflect.Proxy;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class MoneyPageTest {

    /** UniversalAdmin 2.5 and newer asks this again at every click and update of a page that is open. */
    @Test
    void isForThoseWhoMaySeeMoney() {
        UniversalAdmin platform = (UniversalAdmin) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {UniversalAdmin.class},
                (proxy, method, args) -> null);
        MoneyPage page = new MoneyPage(new MoneyGui(platform, null, null), new PlayerRef(UUID.randomUUID(), "Alex"));

        assertTrue(page.mayOpen(viewer("universaladmin.vault.view")));
        assertFalse(page.mayOpen(viewer("universaladmin.players.view")));
    }

    private static Player viewer(String permission) {
        return (Player) Proxy.newProxyInstance(MoneyPageTest.class.getClassLoader(), new Class<?>[] {Player.class},
                (proxy, method, args) -> method.getName().equals("hasPermission") && permission.equals(args[0]));
    }
}
