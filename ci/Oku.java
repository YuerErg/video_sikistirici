import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.UiAutomation;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import java.io.PrintStream;

/**
 * Ekrandaki yazıları okur: her satır "yazı TAB açıklama TAB sol,üst,sağ,alt".
 * "uiautomator dump" ekranın 1 saniye hiç değişmemesini bekler; oynatıcı ve yüzde göstergesi
 * varken bu hiç olmaz. Bu program beklemeden okur. Yalnızca testte kullanılır.
 */
public class Oku {
    static PrintStream out;

    public static void main(String[] args) throws Exception {
        out = new PrintStream(System.out, true, "UTF-8");
        Class<?> type = Class.forName("com.android.uiautomator.core.UiAutomationShellWrapper");
        Object wrapper = type.getConstructor().newInstance();
        type.getMethod("connect").invoke(wrapper);
        UiAutomation automation = (UiAutomation) type.getMethod("getUiAutomation").invoke(wrapper);
        AccessibilityServiceInfo info = automation.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
        automation.setServiceInfo(info);
        AccessibilityNodeInfo root = null;
        for (int i = 0; i < 10 && root == null; i++) {
            root = automation.getRootInActiveWindow();
            if (root == null) Thread.sleep(200);
        }
        if (root != null) {
            out.println("EKRAN");
            walk(root);
        }
        type.getMethod("disconnect").invoke(wrapper);
        System.exit(0);
    }

    static void walk(AccessibilityNodeInfo node) {
        if (!node.isVisibleToUser()) return;
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        String text = clean(node.getText());
        String description = clean(node.getContentDescription());
        if (!text.isEmpty() || !description.isEmpty()) {
            out.println(text + "\t" + description + "\t" + r.left + "," + r.top + "," + r.right + "," + r.bottom);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) walk(child);
        }
    }

    static String clean(CharSequence s) {
        return s == null ? "" : s.toString().replaceAll("\\s+", " ").trim();
    }
}
