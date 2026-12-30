package dev.universaladmin.vault;

import dev.universaladmin.action.ActionResult;
import dev.universaladmin.action.ActionResult.FailureReason;
import dev.universaladmin.core.PlayerRef;
import dev.universaladmin.core.UniversalAdmin;
import dev.universaladmin.gui.ConfirmationDialog;
import dev.universaladmin.gui.ConfirmationDialog.DangerLevel;
import dev.universaladmin.gui.GuiActions;
import dev.universaladmin.gui.GuiForm;
import dev.universaladmin.localization.LocaleScope;
import dev.universaladmin.localization.MessageKey;
import dev.universaladmin.scheduler.TaskScheduler;
import dev.universaladmin.status.Nicks;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/** What the money menus share: the lookups, and the way from a button to a changed balance. */
final class MoneyGui {

    private static final int AMOUNT_LENGTH = 40;

    private final UniversalAdmin platform;
    private final Accounts accounts;
    private final VaultTexts texts;
    private final Logger logger;

    MoneyGui(UniversalAdmin platform, Accounts accounts, Logger logger) {
        this.platform = platform;
        this.accounts = accounts;
        this.texts = new VaultTexts(platform.messages());
        this.logger = logger;
    }

    UniversalAdmin platform() {
        return platform;
    }

    VaultTexts texts() {
        return texts;
    }

    TaskScheduler scheduler() {
        return platform.scheduler();
    }

    MoneyPage page(PlayerRef target) {
        return new MoneyPage(this, target);
    }

    CompletableFuture<Money> money(PlayerRef target) {
        return accounts.money(Bukkit.getOfflinePlayer(target.id()));
    }

    /** @param viewer who will see the answer, {@code null} for the console */
    CompletableFuture<Groups> groups(Player viewer, PlayerRef target) {
        OfflinePlayer player = Bukkit.getOfflinePlayer(target.id());
        Optional<Nicks.Nick> nick = platform.services().get(Nicks.class).flatMap(nicks -> nicks.nick(target.id()));
        return accounts.groups(player, world(viewer, player.getPlayer(), target, nick, Bukkit.getWorlds().getFirst().getName()));
    }

    /**
     * Permission plugins can give out groups and prefixes for single worlds. What counts is the world the player is in,
     * and the main world for somebody offline. The same for somebody the viewer cannot see, or calls by the name behind
     * a nick without the right to look behind it: another group than usual would say that they are here.
     *
     * @param asked how the viewer calls the player
     */
    static String world(Player viewer, Player online, PlayerRef asked, Optional<Nicks.Nick> nick, String mainWorld) {
        if (online == null) {
            return mainWorld;
        }
        boolean behindNick = nick.filter(worn -> worn.realName().equalsIgnoreCase(asked.name())
                && !worn.name().equalsIgnoreCase(asked.name())).isPresent();
        boolean seen = viewer == null || viewer.equals(online)
                || viewer.canSee(online) && (!behindNick || viewer.hasPermission(Nicks.SEE_REAL_NAME.value()));
        return seen ? online.getWorld().getName() : mainWorld;
    }

    /** Asks for amount and reason, and does it. The money page of {@code target} is where this starts and ends. */
    void change(Player viewer, PlayerRef target, MoneyKind kind, Money money) {
        form(viewer, target, kind, money, "", "", null);
    }

    private void form(Player viewer, PlayerRef target, MoneyKind kind, Money money, String amount, String reason, MessageKey problem) {
        GuiForm.Builder form = GuiForm.builder(texts.text("vault.gui.form." + kind.word(), target.name()))
                .message(texts.balance(money));
        if (problem != null) {
            form.message(texts.text(problem.value()));
        }
        form.text("amount", texts.text("vault.gui.form.amount-" + kind.word()), amount, AMOUNT_LENGTH)
                .text("reason", texts.text("vault.gui.form.reason"), reason, MoneyChange.REASON_LENGTH)
                .open(viewer, texts.text("vault.gui.button." + kind.word()), texts.text("gui.cancel"), response -> {
                    Amounts.Parsed parsed = Amounts.parse(response.text("amount"));
                    if (parsed.valid()) {
                        run(viewer, MoneyChange.of(target, kind, parsed.value(), response.textOrNull("reason"), false), money);
                    } else {
                        // Back to the form with what was typed: a slip in a number is no reason to start over.
                        form(viewer, target, kind, money, response.text("amount"), response.text("reason"), parsed.problem());
                    }
                }, () -> page(target).open(viewer));
    }

    private void run(Player viewer, MoneyChange change, Money money) {
        String locale = LocaleScope.current();
        BooleanSupplier stillThere = stillThere(viewer);
        platform.actionExecutor().<MoneyChange, MoneyChanged>execute(change.kind().action(), GuiActions.contextFor(viewer), change)
                .whenComplete((result, error) -> scheduler().runOnMainThread(() -> LocaleScope.run(locale, () -> {
                    if (!viewer.isOnline()) {
                        return;
                    }
                    if (error != null) {
                        logger.log(Level.SEVERE, "Changing the balance of " + change.player().name() + " failed unexpectedly", error);
                        viewer.sendMessage(texts.text("gui.error"));
                    } else if (result instanceof ActionResult.Failure<MoneyChanged> failure
                            && failure.reason() == FailureReason.VALIDATION && stillThere.getAsBoolean()) {
                        if (failure.metadata().containsKey(ChangeMoneyAction.CONFIRM)) {
                            confirm(viewer, change, money, failure);
                        } else {
                            form(viewer, change.player(), change.kind(), money, Amounts.plain(change.amount()),
                                    change.reason() == null ? "" : change.reason(), failure.messageKey());
                        }
                        return;
                    } else {
                        GuiActions.report(viewer, platform.messages(), result, null);
                    }
                    if (stillThere.getAsBoolean()) {
                        page(change.player()).open(viewer);
                    }
                })));
    }

    /** Whether the viewer has not turned to something else since now: nothing pops up over a chest they have opened. */
    private static BooleanSupplier stillThere(Player viewer) {
        AtomicBoolean there = new AtomicBoolean();
        Runnable look = GuiActions.ifStillThere(viewer, () -> there.set(true));
        return () -> {
            there.set(false);
            look.run();
            return there.get();
        };
    }

    private void confirm(Player viewer, MoneyChange change, Money money, ActionResult.Failure<MoneyChanged> failure) {
        List<Component> description = new ArrayList<>();
        description.add(texts.text("vault.gui.confirm.player", change.player().name()));
        description.add(texts.text("vault.gui.confirm.before", failure.metadata().get(ChangeMoneyAction.BEFORE)));
        description.add(texts.text("vault.gui.confirm.after", failure.metadata().get(ChangeMoneyAction.AFTER)));
        if (change.reason() != null) {
            description.add(texts.text("vault.gui.confirm.reason", change.reason()));
        }
        ConfirmationDialog.open(viewer, platform.guiFramework(), platform.messages(),
                texts.text("vault.gui.confirm.title"), description,
                change.kind() == MoneyKind.GIVE ? DangerLevel.WARNING : DangerLevel.DANGEROUS,
                context -> run(viewer, change.confirmedAt((Double) failure.metadata().get(ChangeMoneyAction.SEEN)), money),
                context -> page(change.player()).open(viewer));
    }
}
