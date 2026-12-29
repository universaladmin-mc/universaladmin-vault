package dev.universaladmin.vault;

import dev.universaladmin.localization.ComponentMessages;
import dev.universaladmin.localization.MessageKey;
import dev.universaladmin.localization.MessageService;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;

/** What menus and commands say about somebody's money and groups - also when there is nothing to say. */
final class VaultTexts {

    /** More groups than that are counted, not listed. */
    private static final int LISTED_GROUPS = 5;

    private final MessageService messages;

    VaultTexts(MessageService messages) {
        this.messages = messages;
    }

    Component text(String key, Object... args) {
        return ComponentMessages.render(messages.get(MessageKey.of(key), args));
    }

    Component balance(Money money) {
        return switch (money.state()) {
            case KNOWN -> text("vault.balance.known", money.text());
            case NO_ACCOUNT -> text("vault.balance.no-account");
            case NO_PLUGIN -> text("vault.balance.no-plugin");
            case FAILED -> text("vault.balance.failed");
            case NO_ANSWER -> text("vault.balance.no-answer");
        };
    }

    List<Component> groups(Groups groups) {
        return switch (groups.state()) {
            case KNOWN -> known(groups);
            case NO_PLUGIN -> List.of(text("vault.group.no-plugin"));
            case NO_PLAYER -> List.of(text("vault.group.no-player"));
            case FAILED -> List.of(text("vault.group.failed"));
            case NO_ANSWER -> List.of(text("vault.group.no-answer"));
        };
    }

    private List<Component> known(Groups groups) {
        List<Component> lines = new ArrayList<>();
        lines.add(groups.primary() == null ? text("vault.group.none") : text("vault.group.known", groups.primary()));
        List<String> others = groups.others();
        if (!others.isEmpty()) {
            String listed = String.join(", ", others.subList(0, Math.min(LISTED_GROUPS, others.size())));
            lines.add(others.size() > LISTED_GROUPS
                    ? text("vault.group.others-more", listed, String.valueOf(others.size() - LISTED_GROUPS))
                    : text("vault.group.others", listed));
        }
        if (groups.prefix() != null) {
            lines.add(text("vault.group.prefix").append(Prefixes.render(groups.prefix())));
        }
        return lines;
    }
}
