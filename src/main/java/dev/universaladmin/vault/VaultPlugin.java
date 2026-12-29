package dev.universaladmin.vault;

import dev.universaladmin.core.UniversalAdmin;
import dev.universaladmin.core.UniversalAdminProvider;
import dev.universaladmin.localization.MessageBundles;
import java.util.Optional;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * UniversalAdmin Vault: connects the economy and permission plugins behind
 * Vault to UniversalAdmin. Needs UniversalAdmin 2.3 or newer (permissions that
 * include others, buttons that know what a viewer may do to a player).
 */
public final class VaultPlugin extends JavaPlugin {

    static final String REQUIRED_API = "2.3";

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
        MessageBundles.register(this, universalAdmin.get().messages(), "en_US", "de_DE");
        universalAdmin.get().extensions().register(this, new VaultModule(universalAdmin.get(), this));
        universalAdmin.get().extensions().updatesFrom(this, "universaladmin-mc/universaladmin-vault", "universaladmin-vault-");
    }
}
