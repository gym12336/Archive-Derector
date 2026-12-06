package cn.zipchecker.desktop;

import com.sun.security.auth.module.NTSystem;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class WindowsIntegrity {
    private static final Pattern INTEGRITY_SID = Pattern.compile("S-1-16-([0-9]{1,10})");
    private static final long HIGH_INTEGRITY = 0x3000;

    private WindowsIntegrity() { }

    static boolean isElevated() {
        if (!System.getProperty("os.name", "").startsWith("Windows")) {
            return false;
        }
        try {
            return isHighIntegrity(new NTSystem().getGroupIDs());
        } catch (LinkageError | SecurityException unavailable) {
            return false;
        }
    }

    static boolean isHighIntegrity(String[] groups) {
        if (groups == null) {
            return false;
        }
        for (String sid : groups) {
            Matcher label = INTEGRITY_SID.matcher(sid);
            if (label.matches() && Long.parseLong(label.group(1)) >= HIGH_INTEGRITY) {
                return true;
            }
        }
        return false;
    }
}
