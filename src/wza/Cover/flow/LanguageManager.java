package wza.Cover.flow;

import android.content.Context;
import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.util.DisplayMetrics;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

/** 运行时语言切换：跟随系统 / 中文 / 英文 / 导入的 JSON 语言包。 */
public final class LanguageManager {

    public static final String PACK_FILE = "languages/custom.json";

    private LanguageManager() {
    }

    public static Context wrap(Context base) {
        if (base == null) return null;
        String mode = LanguagePreferences.getMode(base);
        Context localized = base;
        if (LanguagePreferences.MODE_ZH.equals(mode)
                || LanguagePreferences.MODE_EN.equals(mode)) {
            Configuration configuration =
                    new Configuration(base.getResources().getConfiguration());
            configuration.setLocale(new Locale(
                    LanguagePreferences.MODE_EN.equals(mode) ? "en" : "zh"));
            localized = base.createConfigurationContext(configuration);
        }
        if (LanguagePreferences.MODE_PACK.equals(mode)) {
            Map<String, String> pack = readPack(base);
            if (!pack.isEmpty()) {
                try {
                    return new PackContext(localized, pack);
                } catch (Exception ignored) {
                }
            }
        }
        return localized;
    }

    public static String targetLanguageCode(Context context) {
        String mode = LanguagePreferences.getMode(context);
        if (LanguagePreferences.MODE_ZH.equals(mode)) return "zh";
        if (LanguagePreferences.MODE_EN.equals(mode)) return "en";
        if (LanguagePreferences.MODE_PACK.equals(mode)) {
            String code = packLanguage(context);
            if (code.length() > 0) return code;
        }
        String system = Locale.getDefault().getLanguage();
        return system == null ? "" : system;
    }

    public static String targetLanguageName(Context context) {
        String code = targetLanguageCode(context);
        if (code.startsWith("zh")) return "Chinese";
        if (code.startsWith("en")) return "English";
        if (code.startsWith("ja")) return "Japanese";
        if (code.startsWith("ru")) return "Russian";
        if (code.startsWith("ko")) return "Korean";
        if (code.startsWith("fr")) return "French";
        if (code.startsWith("de")) return "German";
        if (code.startsWith("es")) return "Spanish";
        return code.length() == 0 ? "English" : code;
    }

    private static String packLanguage(Context context) {
        File file = new File(context.getFilesDir(), PACK_FILE);
        if (!file.isFile()) return "";
        try {
            JSONObject json = new JSONObject(readText(file));
            return json.optString("_language", "");
        } catch (Exception ignored) {
            return "";
        }
    }

    public static String signature(Context context) {
        String mode = LanguagePreferences.getMode(context);
        File file = new File(context.getFilesDir(), PACK_FILE);
        return mode + ":" + (file.isFile() ? file.lastModified() : 0L)
                + ":" + (file.isFile() ? file.length() : 0L);
    }

    public static void importPack(Context context, InputStream input) throws Exception {
        File file = new File(context.getFilesDir(), PACK_FILE);
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        OutputStream output = new FileOutputStream(file);
        try {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) > 0) output.write(buffer, 0, read);
        } finally {
            output.close();
        }
        JSONObject json = new JSONObject(readText(file));
        LanguagePreferences.setPackName(context, json.optString("_name", "自定义语言包"));
    }

    public static void importBundledPack(Context context, String language) throws Exception {
        InputStream input = context.getAssets().open(
                "language_packs/" + language + ".json");
        try {
            importPack(context, input);
        } finally {
            input.close();
        }
    }

    public static Map<String, String> readPack(Context context) {
        Map<String, String> result = new HashMap<String, String>();
        File file = new File(context.getFilesDir(), PACK_FILE);
        if (!file.isFile()) return result;
        try {
            JSONObject json = new JSONObject(readText(file));
            Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if ("_name".equals(key)) continue;
                if ("_language".equals(key)) continue;
                result.put(key, json.optString(key, ""));
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    private static String readText(File file) throws Exception {
        InputStream input = new FileInputStream(file);
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) > 0) output.write(buffer, 0, read);
            return new String(output.toByteArray(), "UTF-8");
        } finally {
            input.close();
        }
    }

    private static final class PackContext extends android.content.ContextWrapper {
        private final Resources resources;

        PackContext(Context base, Map<String, String> pack) {
            super(base);
            resources = new PackResources(base.getResources(), pack);
        }

        @Override
        public Resources getResources() {
            return resources;
        }

        @Override
        public AssetManager getAssets() {
            return resources.getAssets();
        }

        @Override
        public Context createConfigurationContext(Configuration overrideConfiguration) {
            return new PackContext(super.createConfigurationContext(overrideConfiguration),
                    LanguageManager.readPack(getBaseContext()));
        }
    }

    private static final class PackResources extends Resources {
        private final Resources base;
        private final Map<String, String> pack;

        PackResources(Resources base, Map<String, String> pack) {
            super(base.getAssets(), base.getDisplayMetrics(), base.getConfiguration());
            this.base = base;
            this.pack = pack;
        }

        private String translate(int id) {
            try {
                String name = base.getResourceEntryName(id);
                String value = pack.get(name);
                return value == null ? base.getString(id) : value;
            } catch (Exception e) {
                return base.getString(id);
            }
        }

        @Override
        public String getString(int id) throws NotFoundException {
            return translate(id);
        }

        @Override
        public String getString(int id, Object... formatArgs) throws NotFoundException {
            return String.format(getConfiguration().locale, translate(id), formatArgs);
        }

        @Override
        public CharSequence getText(int id) throws NotFoundException {
            return translate(id);
        }
    }
}
