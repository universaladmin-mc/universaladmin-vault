package dev.universaladmin.vault;

import dev.universaladmin.action.ActionDefinition;
import dev.universaladmin.action.ActionExecutor;
import dev.universaladmin.action.ActionResult;
import dev.universaladmin.action.ActionTarget;
import dev.universaladmin.action.AuditDetails;
import dev.universaladmin.core.UniversalAdmin;
import dev.universaladmin.module.GuiIcon;
import dev.universaladmin.module.Module;
import dev.universaladmin.module.ModuleContext;
import dev.universaladmin.module.ModuleDescriptor;
import dev.universaladmin.module.ModuleId;
import dev.universaladmin.permission.PermissionDefault;
import dev.universaladmin.permission.PermissionDefinition;
import dev.universaladmin.permission.PermissionNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.plugin.Plugin;

/**
 * Everything UniversalAdmin Vault adds, registered while the module is
 * enabled: balance and group on the profile, the money page, three audited
 * actions, {@code /admin money}, and their settings and permissions.
 */
final class VaultModule implements Module {

    static final ModuleId ID = ModuleId.of("vault", "vault");
    static final PermissionNode VIEW = PermissionNode.of("universaladmin.vault.view");
    /** Whoever may open a player's profile. UniversalAdmin's staff ranks all have it. */
    static final String PROFILES = "universaladmin.players.view";
    static final String AUDIT_VIEW = "universaladmin.audit.view";
    /** In the metadata of an audit entry: the amount, as a plain number. */
    static final String AMOUNT = "amount";
    /** The same as the economy plugin writes it. Entries of version 1.0.0 have the plain number here, too. */
    static final String AMOUNT_TEXT = ActionExecutor.AUDIT_ARG_PREFIX + 0;

    private static final ModuleDescriptor DESCRIPTOR = ModuleDescriptor.builder(ID, "Vault")
            .description("Balance and group on the player profile, and audited actions that give, take and set money.")
            .icon(new GuiIcon("gold_ingot", "Vault"))
            .build();

    private final UniversalAdmin platform;
    private final Plugin plugin;

    VaultModule(UniversalAdmin platform, Plugin plugin) {
        this.platform = platform;
        this.plugin = plugin;
    }

    @Override
    public ModuleDescriptor descriptor() {
        return DESCRIPTOR;
    }

    @Override
    public void onEnable(ModuleContext context) {
        Server server = plugin.getServer();
        VaultSettings.register(context);
        VaultSettings settings = new VaultSettings(platform.settings());
        permissions(context);

        VaultServices services = VaultServices.of(server.getServicesManager());
        Accounts accounts = new Accounts(services, platform.scheduler(), settings::timeout, plugin.getLogger());
        context.resources().closeable(accounts::close);
        for (MoneyKind kind : MoneyKind.values()) {
            context.registerAction(definition(new ChangeMoneyAction(kind, accounts, settings, platform.scheduler(),
                    server::getOfflinePlayer, plugin.getLogger()), kind, settings, accounts));
        }
        MoneyGui gui = new MoneyGui(platform, accounts, plugin.getLogger());
        context.registerCommand(new MoneyCommand(gui));
        context.registerPlayerMenuEntry(new MoneyProfileEntry(gui, new NamespacedKey(plugin, "lookup")));

        // A tick later UniversalAdmin has told the server about the permissions, and every plugin has started.
        context.resources().closeable(() -> staffMayLook(server, false));
        platform.scheduler().runOnMainThread(() -> {
            staffMayLook(server, true);
            greet(plugin.getLogger(), services);
        });
    }

    static ActionDefinition<MoneyChange, MoneyChanged> definition(
            ChangeMoneyAction action, MoneyKind kind, ChangeMoneyAction.Rules settings, Accounts accounts) {
        return ActionDefinition.builder(action)
                .permission(kind.permission())
                .module(ID.key().name())
                .validator(ChangeMoneyAction.validator(settings))
                .target(change -> Optional.of(ActionTarget.player(change.player().id(), change.player().name())))
                .auditSummary(change -> summary(kind, accounts.text(change.amount()), change.player().name()))
                .auditArgs(change -> List.of(accounts.text(change.amount())))
                .auditDetails(VaultModule::details)
                .build();
    }

    private static String summary(MoneyKind kind, String amount, String player) {
        return switch (kind) {
            case GIVE -> "Gave " + player + " " + amount;
            case TAKE -> "Took " + amount + " from " + player;
            case SET -> "Set the balance of " + player + " to " + amount;
        };
    }

    /**
     * What was wanted and what came of it: the balances are the ones the economy plugin gave, not calculated ones. In the
     * metadata they are plain numbers: "$1.2M" before and after says nothing.
     */
    static AuditDetails details(MoneyChange change, ActionResult<MoneyChanged> result) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put(AMOUNT, Amounts.plain(change.amount()));
        AuditDetails.Builder details = AuditDetails.builder().reason(change.reason());
        if (result instanceof ActionResult.Success<MoneyChanged> success) {
            MoneyChanged changed = success.value();
            metadata.put("economy", changed.plugin());
            metadata.put("before", changed.before().plain());
            details.oldValue(changed.before().text());
            if (changed.unclear()) {
                metadata.put("after", "unclear");
            } else {
                metadata.put("after", changed.after().plain());
                details.newValue(changed.after().text());
            }
            if (changed.expected() != null) {
                metadata.put("expected", changed.expected().plain());
            }
        }
        return details.metadata(metadata).build();
    }

    private static void permissions(ModuleContext context) {
        context.registerPermission(new PermissionDefinition(VIEW, "See a player's balance, group and prefix", PermissionDefault.OP));
        context.registerPermission(new PermissionDefinition(MoneyKind.GIVE.permission(),
                "Give players money", PermissionDefault.OP, Set.of(VIEW)));
        context.registerPermission(new PermissionDefinition(MoneyKind.TAKE.permission(),
                "Take money from players", PermissionDefault.OP, Set.of(VIEW)));
        context.registerPermission(new PermissionDefinition(MoneyKind.SET.permission(),
                "Set a player's balance", PermissionDefault.OP, Set.of(VIEW)));
    }

    /**
     * Makes {@link #VIEW} a part of {@link #PROFILES}: who may look at a player also sees their balance, without a
     * permission to give out after installing this. {@code universaladmin.vault.view: false} takes it away from somebody.
     */
    private static void staffMayLook(Server server, boolean on) {
        org.bukkit.permissions.Permission profiles = server.getPluginManager().getPermission(PROFILES);
        org.bukkit.permissions.Permission view = server.getPluginManager().getPermission(VIEW.value());
        if (profiles == null || on && view == null) {
            return;
        }
        if (on) {
            profiles.getChildren().put(VIEW.value(), true);
        } else {
            profiles.getChildren().remove(VIEW.value());
        }
        profiles.recalculatePermissibles();
    }

    /** Says once what was found: "there is no balance" is hard to explain from the menu alone. */
    private static void greet(Logger logger, VaultServices services) {
        String groups = services.permission().filter(Permission::hasGroupSupport).map(Permission::getName).orElse("none with groups");
        Optional<Economy> economy = services.economy();
        if (economy.isPresent()) {
            logger.info("Economy plugin: " + Accounts.name(economy.get()) + " - permission plugin: " + groups);
        } else {
            logger.warning("Vault has found no economy plugin, so there is no balance to show or change. Vault itself keeps no "
                    + "money: it needs an economy plugin, for example EssentialsX. Permission plugin: " + groups);
        }
    }
}
