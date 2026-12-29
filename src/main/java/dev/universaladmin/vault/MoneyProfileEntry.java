package dev.universaladmin.vault;

import dev.universaladmin.core.PlayerRef;
import dev.universaladmin.gui.GuiButton;
import dev.universaladmin.gui.GuiClickContext;
import dev.universaladmin.gui.GuiItem;
import dev.universaladmin.gui.GuiView;
import dev.universaladmin.gui.PlayerMenuEntry;
import dev.universaladmin.localization.LocaleScope;
import dev.universaladmin.permission.PermissionNode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * Balance and group on a player's profile, and the way to their money page.
 *
 * <p>The profile wants its button right away, the economy plugin may need
 * longer. So the button says that it is loading and is replaced when the
 * answers are there - if it is still on the screen then, which a mark on the
 * item tells: the viewer may be looking at somebody else by now.
 */
final class MoneyProfileEntry implements PlayerMenuEntry {

    private final MoneyGui gui;
    private final NamespacedKey mark;

    MoneyProfileEntry(MoneyGui gui, NamespacedKey mark) {
        this.gui = gui;
        this.mark = mark;
    }

    @Override
    public String id() {
        return "vault:money";
    }

    @Override
    public int order() {
        return 30;
    }

    @Override
    public PermissionNode permission() {
        return VaultModule.VIEW;
    }

    @Override
    public GuiItem icon(Player viewer, PlayerRef target) {
        VaultTexts texts = gui.texts();
        ItemStack loading = item(List.of(texts.text("gui.loading"))).itemStack();
        String lookup = UUID.randomUUID().toString();
        loading.editMeta(meta -> meta.getPersistentDataContainer().set(mark, PersistentDataType.STRING, lookup));
        String locale = LocaleScope.current();
        gui.money(target).thenAcceptBoth(gui.groups(viewer, target), (money, groups) -> gui.scheduler().runOnMainThread(
                () -> LocaleScope.run(locale, () -> {
                    List<Component> lines = new ArrayList<>();
                    lines.add(texts.balance(money));
                    lines.addAll(texts.groups(groups));
                    replace(viewer, lookup, GuiButton.of(item(lines), context -> onClick(context, target)));
                })));
        return new GuiItem(loading);
    }

    @Override
    public void onClick(GuiClickContext context, PlayerRef target) {
        context.open(gui.page(target));
    }

    private GuiItem item(List<Component> lines) {
        List<Component> lore = new ArrayList<>(lines);
        lore.add(gui.texts().text("vault.gui.profile.hint"));
        return GuiItem.of(Material.GOLD_INGOT, gui.texts().text("vault.gui.profile.title"), lore);
    }

    private void replace(Player viewer, String lookup, GuiButton button) {
        if (!viewer.isOnline()) {
            return;
        }
        Inventory open = viewer.getOpenInventory().getTopInventory();
        GuiView.of(open).ifPresent(view -> {
            for (int slot = 0; slot < open.getSize(); slot++) {
                ItemStack item = open.getItem(slot);
                if (item != null && item.hasItemMeta()
                        && lookup.equals(item.getItemMeta().getPersistentDataContainer().get(mark, PersistentDataType.STRING))) {
                    view.place(slot, button, viewer);
                }
            }
        });
    }
}
