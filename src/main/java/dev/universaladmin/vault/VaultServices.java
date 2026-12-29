package dev.universaladmin.vault;

import java.util.Optional;
import net.milkbowl.vault.chat.Chat;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicesManager;

/**
 * The plugins behind Vault. Asked for each time and never kept: economy
 * plugins register themselves whenever they are ready, some long after the
 * server has started, and another one can take over at any time.
 */
interface VaultServices {

    Optional<Economy> economy();

    Optional<Permission> permission();

    Optional<Chat> chat();

    static VaultServices of(ServicesManager services) {
        return new VaultServices() {
            @Override
            public Optional<Economy> economy() {
                return find(Economy.class);
            }

            @Override
            public Optional<Permission> permission() {
                return find(Permission.class);
            }

            @Override
            public Optional<Chat> chat() {
                return find(Chat.class);
            }

            private <T> Optional<T> find(Class<T> type) {
                return Optional.ofNullable(services.getRegistration(type)).map(RegisteredServiceProvider::getProvider);
            }
        };
    }
}
