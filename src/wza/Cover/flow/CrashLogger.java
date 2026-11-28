package wza.Cover.flow;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 未捕获异常记录器：把崩溃堆栈写入应用私有目录的 {@code last_crash.txt}。
 *
 * <p>闪退时 logcat 常常拿不到（用户不在电脑前、或被系统截断），把堆栈落盘后
 * 下一次启动就能读到具体原因，便于定位。</p>
 *
 * <p>安装时保存系统原有的处理器，记录完成后仍然转发给它，因此不会改变系统行为。</p>
 */
public final class CrashLogger implements Thread.UncaughtExceptionHandler {

    private static final String TAG = "CoverFlow";
    private static final String FILE_NAME = "last_crash.txt";
    /** 同一进程内只安装一次。 */
    private static boolean installed;

    private final Context context;
    private final Thread.UncaughtExceptionHandler previous;

    private CrashLogger(Context context, Thread.UncaughtExceptionHandler previous) {
        this.context = context.getApplicationContext();
        this.previous = previous;
    }

    /** 安装全局未捕获异常处理器（重复调用无副作用）。 */
    public static void install(Context context) {
        if (installed) {
            return;
        }
        installed = true;
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new CrashLogger(context, previous));
    }

    @Override
    public void uncaughtException(Thread thread, Throwable throwable) {
        writeReport(thread, throwable);
        if (previous != null) {
            previous.uncaughtException(thread, throwable);
        }
    }

    private void writeReport(Thread thread, Throwable throwable) {
        try {
            StringWriter buffer = new StringWriter();
            PrintWriter writer = new PrintWriter(buffer);
            writer.println("time: " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                    .format(new Date()));
            writer.println("thread: " + (thread == null ? "?" : thread.getName()));
            writer.println("version: " + appVersion());
            throwable.printStackTrace(writer);
            writer.flush();

            String report = buffer.toString();
            Log.e(TAG, "crash captured\n" + report);

            File file = crashFile();
            if (file == null) {
                return;
            }
            FileOutputStream output = new FileOutputStream(file, false);
            try {
                output.write(report.getBytes("UTF-8"));
                output.flush();
            } finally {
                output.close();
            }
        } catch (Throwable ignored) {
            // 记录崩溃时自身出错也不能再抛异常，否则会掩盖原始堆栈
        }
    }

    /** 上一次崩溃的报告内容；没有崩溃记录时返回 null。 */
    public static String readLastCrash(Context context) {
        if (context == null) {
            return null;
        }
        File file = crashFileOf(context.getApplicationContext());
        if (file == null || !file.exists()) {
            return null;
        }
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new FileReader(file));
            StringBuilder builder = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                builder.append(line).append('\n');
            }
            return builder.toString();
        } catch (IOException e) {
            return null;
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /** 清除崩溃记录（已经读取并处理过之后调用）。 */
    public static void clear(Context context) {
        if (context == null) {
            return;
        }
        File file = crashFileOf(context.getApplicationContext());
        if (file != null && file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    private File crashFile() {
        return crashFileOf(context);
    }

    private static File crashFileOf(Context context) {
        File dir = context.getExternalFilesDir(null);
        if (dir == null) {
            dir = context.getFilesDir();
        }
        return dir == null ? null : new File(dir, FILE_NAME);
    }

    private String appVersion() {
        try {
            return context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }
}
