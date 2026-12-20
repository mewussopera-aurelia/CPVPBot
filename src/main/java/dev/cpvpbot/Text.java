package dev.cpvpbot;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;

import java.util.Map;

/** MiniMessage + klasik &amp; kodları + &amp;#RRGGBB hex desteği. */
public final class Text {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final String[][] LEGACY = {
            {"0", "black"}, {"1", "dark_blue"}, {"2", "dark_green"}, {"3", "dark_aqua"},
            {"4", "dark_red"}, {"5", "dark_purple"}, {"6", "gold"}, {"7", "gray"},
            {"8", "dark_gray"}, {"9", "blue"}, {"a", "green"}, {"b", "aqua"},
            {"c", "red"}, {"d", "light_purple"}, {"e", "yellow"}, {"f", "white"},
            {"l", "bold"}, {"o", "italic"}, {"n", "underlined"}, {"m", "strikethrough"},
            {"k", "obfuscated"}, {"r", "reset"}};

    private Text() {}

    public static Component parse(String s, Map<String, String> placeholders) {
        if (s == null) return Component.empty();
        if (placeholders != null) {
            for (Map.Entry<String, String> e : placeholders.entrySet()) {
                s = s.replace("{" + e.getKey() + "}", e.getValue());
            }
        }
        s = s.replaceAll("(?i)&#([0-9a-f]{6})", "<#$1>");
        for (String[] p : LEGACY) {
            s = s.replace("&" + p[0], "<" + p[1] + ">").replace("&" + p[0].toUpperCase(), "<" + p[1] + ">");
        }
        return MM.deserialize(s);
    }
}
