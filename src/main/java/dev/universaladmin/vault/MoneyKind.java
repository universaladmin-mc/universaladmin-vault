package dev.universaladmin.vault;

import dev.universaladmin.action.ActionId;
import dev.universaladmin.permission.PermissionNode;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** The three things staff can do to a balance - each an action with a permission of its own. */
enum MoneyKind {
    GIVE,
    TAKE,
    SET;

    /** As typed in a command, and in the names of the action, the permission and the texts. */
    String word() {
        return name().toLowerCase(Locale.ROOT);
    }

    ActionId action() {
        return ActionId.of("vault", word());
    }

    PermissionNode permission() {
        return PermissionNode.of("universaladmin.vault." + word());
    }

    static Optional<MoneyKind> of(String word) {
        return Arrays.stream(values()).filter(kind -> kind.word().equalsIgnoreCase(word)).findFirst();
    }
}
