package dev.universaladmin.vault;

import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.minimessage.tag.standard.StandardTags;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

/**
 * A prefix as players see it in the chat. Which notation it is in is up to the
 * chat plugin that shows it: {@code &c[Admin]}, {@code &#ff0000[Admin]} or
 * {@code <red>[Admin]}. Only colours and decorations count, nothing to click.
 */
final class Prefixes {

    private static final Pattern HEX = Pattern.compile("(?i)[&\u00a7]#([0-9a-f]{6})");
    private static final Pattern CODE = Pattern.compile("(?i)&([0-9a-fk-orx])");
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character(LegacyComponentSerializer.SECTION_CHAR).hexColors().useUnusualXRepeatedCharacterHexFormat().build();
    private static final MiniMessage TAGS = MiniMessage.builder().tags(TagResolver.resolver(
            StandardTags.color(), StandardTags.decorations(), StandardTags.gradient(), StandardTags.rainbow(), StandardTags.reset())).build();

    private Prefixes() {
    }

    static Component render(String prefix) {
        String codes = HEX.matcher(prefix).replaceAll(match -> "\u00a7x" + match.group(1).replaceAll("(.)", "\u00a7$1"));
        codes = CODE.matcher(codes).replaceAll("\u00a7$1");
        return codes.indexOf(LegacyComponentSerializer.SECTION_CHAR) >= 0 ? LEGACY.deserialize(codes) : TAGS.deserialize(codes);
    }
}
