package dev.universaladmin.vault;

import dev.universaladmin.command.Arguments;
import dev.universaladmin.command.BaseAdminCommand;
import dev.universaladmin.command.CommandInvocation;
import dev.universaladmin.command.CommandMessages;
import dev.universaladmin.core.PlayerRef;
import dev.universaladmin.localization.LocaleScope;
import dev.universaladmin.localization.MessageKey;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * {@code /admin money <player> [give|take|set <amount> [reason]] [confirm]}.
 * No shortcut without {@code /admin}: {@code /money} and {@code /eco} belong to
 * the economy plugin.
 */
final class MoneyCommand extends BaseAdminCommand {

    private static final String CONFIRM = "confirm";

    private final MoneyGui gui;

    MoneyCommand(MoneyGui gui) {
        super("money", VaultModule.VIEW, MessageKey.of("vault.command.money.usage"), MessageKey.of("vault.command.money.description"));
        aliases("balance", "eco");
        this.gui = gui;
    }

    /** What was typed after the player: a change, or what is wrong with it. */
    record Typed(MoneyKind kind, String amount, String reason, boolean confirmed) {

        /** @return empty if it is none of give, take and set, or without an amount */
        static Optional<Typed> of(List<String> words) {
            boolean confirmed = words.size() > 2 && words.getLast().equalsIgnoreCase(CONFIRM);
            List<String> rest = confirmed ? words.subList(0, words.size() - 1) : words;
            if (rest.size() < 2) {
                return Optional.empty();
            }
            return MoneyKind.of(rest.getFirst())
                    .map(kind -> new Typed(kind, rest.get(1), String.join(" ", rest.subList(2, rest.size())), confirmed));
        }
    }

    @Override
    public void execute(CommandInvocation invocation) {
        if (invocation.argCount() == 0) {
            invocation.usage(this);
            return;
        }
        if (invocation.argCount() == 1) {
            invocation.withPlayer(0, player -> show(invocation, player));
            return;
        }
        Optional<Typed> typed = Typed.of(invocation.args().subList(1, invocation.argCount()));
        if (typed.isEmpty()) {
            invocation.usage(this);
            return;
        }
        Typed change = typed.get();
        if (!invocation.hasPermission(change.kind().permission())) {
            invocation.reply(CommandMessages.NO_PERMISSION);
            return;
        }
        Amounts.Parsed amount = Amounts.parse(change.amount());
        if (!amount.valid()) {
            invocation.reply(amount.problem());
            return;
        }
        invocation.withPlayer(0, player -> invocation.run(change.kind().action(),
                MoneyChange.of(player, change.kind(), amount.value(), change.reason(), change.confirmed())));
    }

    /** The money page, or the same in lines for a sender without a screen. */
    private void show(CommandInvocation invocation, PlayerRef player) {
        if (invocation.player().isPresent()) {
            gui.page(player).open(invocation.player().get());
            return;
        }
        VaultTexts texts = new VaultTexts(invocation.messages());
        gui.money(player).thenAcceptBoth(gui.groups(player), (money, groups) -> LocaleScope.run(invocation.locale(), () -> {
            invocation.reply("vault.command.money.header", player.name());
            invocation.send(texts.balance(money));
            texts.groups(groups).forEach(invocation::send);
        }));
    }

    @Override
    public List<String> complete(CommandInvocation invocation) {
        String current = invocation.currentArg().toLowerCase(Locale.ROOT);
        return switch (invocation.argCount()) {
            case 0, 1 -> Arguments.visiblePlayerNames(invocation.sender());
            case 2 -> Arrays.stream(MoneyKind.values()).filter(kind -> invocation.hasPermission(kind.permission()))
                    .map(MoneyKind::word).filter(word -> word.startsWith(current)).toList();
            case 3 -> List.of();
            default -> Stream.of(CONFIRM).filter(word -> word.startsWith(current)).toList();
        };
    }
}
