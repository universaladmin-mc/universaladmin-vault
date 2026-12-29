package dev.universaladmin.vault;

import dev.universaladmin.action.ActionTarget;
import dev.universaladmin.audit.AuditEvent;
import dev.universaladmin.audit.AuditQuery;
import dev.universaladmin.core.PlayerRef;
import dev.universaladmin.gui.AbstractGuiPage;
import dev.universaladmin.gui.GuiButton;
import dev.universaladmin.gui.GuiGlass;
import dev.universaladmin.gui.GuiItem;
import dev.universaladmin.gui.GuiPageId;
import dev.universaladmin.gui.GuiRenderContext;
import dev.universaladmin.gui.GuiRows;
import dev.universaladmin.gui.GuiView;
import dev.universaladmin.localization.LocaleScope;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * A player's money: balance and group (light blue), giving, taking and setting
 * (orange) and the last changes by staff out of the audit log (blue), for those
 * who may read that.
 */
final class MoneyPage extends AbstractGuiPage {

    private static final int ABOUT_ROW = 0;
    private static final int CHANGE_ROW = 1;
    private static final int HISTORY_ROW = 2;
    private static final int HISTORY_LENGTH = 8;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());
    private static final Map<MoneyKind, Material> ICONS = Map.of(
            MoneyKind.GIVE, Material.EMERALD, MoneyKind.TAKE, Material.REDSTONE, MoneyKind.SET, Material.COMPARATOR);

    private final MoneyGui gui;
    private final PlayerRef target;

    MoneyPage(MoneyGui gui, PlayerRef target) {
        super(GuiPageId.of("vault", "money"), gui.platform().guiFramework(), gui.platform().messages());
        this.gui = gui;
        this.target = target;
    }

    @Override
    protected boolean mayOpen(Player viewer) {
        return viewer.hasPermission(VaultModule.VIEW.value());
    }

    @Override
    protected Component title(Player viewer) {
        return text("vault.gui.page.title", target.name());
    }

    @Override
    protected GuiGlass accent() {
        return GuiGlass.YELLOW;
    }

    @Override
    protected GuiItem header(Player viewer) {
        return GuiItem.of(Material.GOLD_INGOT, title(viewer));
    }

    @Override
    protected void renderContent(GuiRenderContext context) {
        GuiView view = context.view();
        Player viewer = context.viewer();
        GuiItem loading = GuiItem.of(framework.icons().loading(), text("gui.loading"));
        GuiRows.place(view, viewer, ABOUT_ROW, 0, GuiGlass.LIGHT_BLUE, text("vault.gui.page.about"),
                List.of(GuiButton.display(loading), GuiButton.display(loading)));
        when(gui.money(target), view, viewer, money -> {
            view.place(GuiRows.slot(ABOUT_ROW, 1), GuiItem.of(Material.GOLD_INGOT, gui.texts().balance(money)));
            GuiRows.place(view, viewer, CHANGE_ROW, 0, GuiGlass.ORANGE, text("vault.gui.page.change"), changeButtons(money));
        });
        when(gui.groups(viewer, target), view, viewer, groups -> {
            List<Component> lines = gui.texts().groups(groups);
            view.place(GuiRows.slot(ABOUT_ROW, 2), GuiItem.of(Material.NAME_TAG, lines.getFirst(), lines.subList(1, lines.size())));
        });
        if (viewer.hasPermission(VaultModule.AUDIT_VIEW)) {
            when(gui.platform().auditService().query(AuditQuery.builder().targetId(target.id().toString()).module(VaultModule.ID.key().name())
                    .success(true).pageSize(HISTORY_LENGTH).build()), view, viewer, page -> history(view, viewer, page.items()));
        }
    }

    /** Draws an answer into the page if that is still open when it comes. */
    private <T> void when(CompletableFuture<T> answer, GuiView view, Player viewer, Consumer<T> draw) {
        String locale = LocaleScope.current();
        answer.thenAccept(value -> gui.scheduler().runOnMainThread(() -> LocaleScope.run(locale, () -> {
            if (view.isOpenFor(viewer)) {
                draw.accept(value);
            }
        })));
    }

    private List<GuiButton> changeButtons(Money money) {
        List<GuiButton> buttons = new ArrayList<>();
        for (MoneyKind kind : MoneyKind.values()) {
            GuiItem item = GuiItem.of(ICONS.get(kind), text("vault.gui.button." + kind.word()),
                    List.of(text("vault.gui.button." + kind.word() + "-hint")));
            // Taking from somebody without an account is as impossible as any change without an economy plugin.
            boolean possible = money.changeable() && !(kind == MoneyKind.TAKE && money.state() == Money.State.NO_ACCOUNT);
            buttons.add(possible
                    ? new GuiButton(item, kind.permission(), context -> gui.change(context.viewer(), target, kind, money))
                            .against(kind.action(), ActionTarget.player(target.id(), target.name()))
                    : new GuiButton(item.unavailable(gui.texts().balance(money)), kind.permission(), context -> { }));
        }
        return buttons;
    }

    private void history(GuiView view, Player viewer, List<AuditEvent> events) {
        List<GuiButton> entries = new ArrayList<>();
        for (AuditEvent event : events) {
            entries.add(GuiButton.display(entry(event)));
        }
        if (entries.isEmpty()) {
            entries.add(GuiButton.display(GuiItem.of(framework.icons().empty(), text("vault.gui.history.empty"))));
        }
        GuiRows.place(view, viewer, HISTORY_ROW, 0, GuiGlass.BLUE, text("vault.gui.page.history"), entries);
    }

    private GuiItem entry(AuditEvent event) {
        String kind = event.type().key().name();
        Object amount = event.metadata().get(VaultModule.AMOUNT_TEXT);
        List<Component> lore = new ArrayList<>();
        lore.add(text("vault.gui.history.time", TIME.format(event.timestamp())));
        if (event.oldValue() != null && event.newValue() != null) {
            lore.add(text("vault.gui.history.balance", event.oldValue(), event.newValue()));
        } else if (event.oldValue() != null) {
            lore.add(text("vault.gui.history.unclear", event.oldValue()));
        }
        lore.add(event.reason() == null ? text("vault.gui.history.no-reason") : text("vault.gui.history.reason", event.reason()));
        return GuiItem.of(Material.PAPER, text("vault.gui.history." + kind, event.actor().displayName(), String.valueOf(amount)), lore);
    }
}
