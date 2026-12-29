package dev.universaladmin.vault;

import dev.universaladmin.core.UniversalAdmin;
import dev.universaladmin.core.UniversalAdminProvider;
import dev.universaladmin.localization.MessageBundles;
import java.util.Optional;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * UniversalAdmin Vault: connects the economy and permission plugins behind
 * Vault to UniversalAdmin. Needs UniversalAdmin 2.3 or newer (permissions that
 * include others, buttons that know what a viewer may do to a player).
 */
public final class VaultPlugin extends JavaPlugin implements Listener {

    static final String REQUIRED_API = "2.3";
    private static final String VAULT = "Vault";

    @Override
    public void onEnable() {
        Optional<UniversalAdmin> universalAdmin = UniversalAdminProvider.find();
        if (universalAdmin.isEmpty()) {
            getLogger().severe("UniversalAdmin is not running - UniversalAdminVault needs it and disables itself.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        if (!ApiVersion.atLeast(REQUIRED_API)) {
            getLogger().severe("UniversalAdminVault needs UniversalAdmin " + REQUIRED_API + " or newer - please update it "
                    + "(/admin update), then restart the server.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        if (!getServer().getPluginManager().isPluginEnabled(VAULT)) {
            getLogger().severe("Vault has not started - UniversalAdminVault needs it and disables itself.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(this, this);
        MessageBundles.register(this, universalAdmin.get().messages(), "en_US", "de_DE");
        universalAdmin.get().extensions().register(this, new VaultModule(universalAdmin.get(), this));
        universalAdmin.get().extensions().updatesFrom(this, "universaladmin-mc/universaladmin-vault", "universaladmin-vault-");
    }

    /**
     * Vault takes its classes with it. Whatever asks for one of them afterwards throws, and if that is the button on a
     * player's profile, the rest of the profile is missing, too.
     */
    @EventHandler
    public void onPluginDisable(PluginDisableEvent event) {
        if (event.getPlugin().getName().equals(VAULT)) {
            getLogger().warning("Vault has been disabled, so UniversalAdminVault disables itself. Restart the server to use both again.");
            getServer().getPluginManager().disablePlugin(this);
        }
    }
}
