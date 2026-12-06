package cn.zipchecker.desktop;

public final class WindowsIntegrityTest {
    public static void main(String[] args) {
        expect(false, null);
        expect(false, new String[]{"S-1-5-32-544", "S-1-16-8192"});
        expect(false, new String[]{"S-1-16-8448"});
        expect(true, new String[]{"S-1-16-12288"});
        expect(true, new String[]{"S-1-16-16384"});
        System.out.println("Windows integrity classification checks passed.");
    }

    private static void expect(boolean elevated, String[] groups) {
        if (WindowsIntegrity.isHighIntegrity(groups) != elevated) {
            throw new AssertionError("Incorrect integrity classification for " + java.util.Arrays.toString(groups));
        }
    }
}
