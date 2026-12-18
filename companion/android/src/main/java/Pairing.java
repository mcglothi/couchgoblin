package net.timmcg.couchgoblin.companion;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Pairing {
    private static final String PART = "(0|[1-9][0-9]{0,2})";
    private static final Pattern LINK = Pattern.compile("http://" + PART + "[.]" + PART +
            "[.]" + PART + "[.]" + PART + ":([1-9][0-9]{0,4})(?:/(?:#t=[a-zA-Z0-9_-]{1,256})?)?");

    static String origin(String input) {
        Matcher m = LINK.matcher(input);
        if (!m.matches()) return null;
        int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(2));
        if (!(a == 10 || a == 172 && b >= 16 && b <= 31 || a == 192 && b == 168)) return null;
        if (b > 255 || Integer.parseInt(m.group(3)) > 255 || Integer.parseInt(m.group(4)) > 255
                || Integer.parseInt(m.group(5)) > 65535) return null;
        return input.substring(0, m.end(5));
    }
}
