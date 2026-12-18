package app.aster.vpn;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Provider load shown separately from local latency. */
final class ServerPresentation {
    private static final Pattern LOAD = Pattern.compile("[🟢🟡🟠🔴⚪⚫]\\uFE0F?\\s*(\\d{1,3})\\s*%");

    private static final Pattern FLAG = Pattern.compile(
            "^\\s*([\\x{1F1E6}-\\x{1F1FF}]{2}\\uFE0F?)[\\s\\p{Z}]*");

    static String leadingFlag(String title) {
        Matcher match = FLAG.matcher(title);
        return match.find() && match.end() < title.length() ? match.group(1) : "";
    }

    static String withoutLeadingFlag(String title) {
        String clean = FLAG.matcher(title).replaceFirst("");
        return clean.isEmpty() ? title : clean;
    }

    static Integer load(String name) {
        Matcher match = LOAD.matcher(name);
        if (!match.find()) return null;
        int load = Integer.parseInt(match.group(1));
        return load <= 100 ? load : null;
    }

    static String title(String name) {
        if (load(name) == null) return name;
        String clean = LOAD.matcher(name).replaceFirst("").replaceAll("\\s{2,}", " ").trim();
        return clean.isEmpty() ? name : clean;
    }
}
