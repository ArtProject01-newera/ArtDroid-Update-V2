package com.alfadesk.artdroid.installer;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import androidx.core.content.ContextCompat;

import com.alfadesk.artdroid.utils.ConfigManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Installs verified APK packages using the official Android PackageInstaller API.
 * Strictly respects Android unknown-app-sources permission rules and Google Play Protect
 * verification dialogs — never disables security protections or uses hidden APIs.
 */
public class ApkInstallerManager {

    private static final String ACTION_INSTALL_COMMIT = "com.alfadesk.artdroid.ACTION_APK_INSTALL_COMMIT";
    private static final String EXTRA_SESSION_ID = "artdroid_install_session_id";

    public interface InstallCallback {
        void onProgress(int percent, String statusMessage);
        void onAwaitingUserOrSecurity(String statusMessage);
        void onFinished(boolean success, String statusMessage);
    }

    private static final ExecutorService IO_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static boolean canRequestPackageInstalls(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                return context.getPackageManager().canRequestPackageInstalls();
            } catch (Exception e) {
                return false;
            }
        }
        return true;
    }

    public static boolean openUnknownAppSourcesSettings(Context context) {
        if (context == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES);
                i.setData(Uri.parse("package:" + context.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(i);
                return true;
            } catch (Exception ignored) {
                return false;
            }
        }
        return true;
    }

    public static void installApk(Context context,
                                  ApkSecurityInspector.ApkReport report,
                                  InstallCallback callback) {
        if (context == null || callback == null) return;
        final Context appCtx = context.getApplicationContext();
        final boolean en = "en".equalsIgnoreCase(new ConfigManager(appCtx).getAiLanguage());

        if (report == null || report.apkFile == null || !report.canProceedToSystemInstaller()) {
            String msg = (report != null && !report.errorDetail.isEmpty())
                    ? report.errorDetail
                    : (en ? "Invalid APK package." : "File APK tidak valid.");
            callback.onFinished(false, msg);
            return;
        }

        if (!canRequestPackageInstalls(appCtx)) {
            callback.onFinished(false, en
                    ? "Permission to install apps from this source is required in Android Settings."
                    : "Izin pemasangan aplikasi dari sumber ini harus diaktifkan terlebih dahulu di Pengaturan Android.");
            return;
        }

        final File apkFile = report.apkFile;
        MAIN.post(() -> callback.onProgress(5, en
                ? "Preparing official Android PackageInstaller session…"
                : "Menyiapkan sesi resmi Android PackageInstaller…"));

        IO_EXECUTOR.execute(() -> {
            PackageInstaller packageInstaller = appCtx.getPackageManager().getPackageInstaller();
            PackageInstaller.Session session = null;
            int sessionId = -1;
            try {
                PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                        PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                if (report.packageName != null && !report.packageName.isEmpty()) {
                    params.setAppPackageName(report.packageName);
                }
                if (report.fileSizeBytes > 0) {
                    params.setSize(report.fileSizeBytes);
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
                }

                sessionId = packageInstaller.createSession(params);
                session = packageInstaller.openSession(sessionId);

                final int createdSessionId = sessionId;
                final String uniqueAction = ACTION_INSTALL_COMMIT + "." + createdSessionId;
                final BroadcastReceiver[] receiverHolder = new BroadcastReceiver[1];
                receiverHolder[0] = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context rCtx, Intent intent) {
                        if (intent == null) return;
                        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                        String sysMsg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);

                        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                            Intent confirmIntent = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                            if (confirmIntent != null) {
                                confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                try {
                                    appCtx.startActivity(confirmIntent);
                                    MAIN.post(() -> callback.onAwaitingUserOrSecurity(en
                                            ? "Waiting for Android installation & Google Play Protect verification…"
                                            : "Menunggu konfirmasi pemasangan & verifikasi keamanan Google Play Protect…"));
                                    return;
                                } catch (Exception launchErr) {
                                    safeUnregister(appCtx, receiverHolder[0]);
                                    MAIN.post(() -> callback.onFinished(false, en
                                            ? "Unable to open Android installation confirmation dialog."
                                            : "Gagal membuka dialog konfirmasi pemasangan Android."));
                                    return;
                                }
                            }
                        }

                        safeUnregister(appCtx, receiverHolder[0]);
                        boolean ok = (status == PackageInstaller.STATUS_SUCCESS);
                        String userMessage = mapStatusCodeToUserMessage(status, sysMsg, en);
                        MAIN.post(() -> callback.onFinished(ok, userMessage));
                    }
                };

                IntentFilter filter = new IntentFilter(uniqueAction);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    appCtx.registerReceiver(receiverHolder[0], filter, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    ContextCompat.registerReceiver(appCtx, receiverHolder[0], filter, ContextCompat.RECEIVER_NOT_EXPORTED);
                }

                long totalBytes = Math.max(1L, apkFile.length());
                long copied = 0L;
                int lastPercent = -1;
                try (InputStream in = new FileInputStream(apkFile);
                     OutputStream out = session.openWrite("base.apk", 0, totalBytes)) {
                    byte[] buffer = new byte[65536];
                    int len;
                    while ((len = in.read(buffer)) != -1) {
                        out.write(buffer, 0, len);
                        copied += len;
                        int pct = (int) Math.min(95L, (copied * 90L) / totalBytes + 5L);
                        if (pct != lastPercent) {
                            lastPercent = pct;
                            final int reportPct = pct;
                            MAIN.post(() -> callback.onProgress(reportPct, en
                                    ? "Streaming APK to system installer (" + reportPct + "%)…"
                                    : "Mengirim APK ke sistem instalasi (" + reportPct + "%)…"));
                        }
                    }
                    session.fsync(out);
                }

                Intent callbackIntent = new Intent(uniqueAction);
                callbackIntent.setPackage(appCtx.getPackageName());
                callbackIntent.putExtra(EXTRA_SESSION_ID, createdSessionId);

                int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    piFlags |= PendingIntent.FLAG_MUTABLE;
                }
                PendingIntent statusSender = PendingIntent.getBroadcast(
                        appCtx, createdSessionId, callbackIntent, piFlags);

                MAIN.post(() -> callback.onProgress(98, en
                        ? "Verifying APK integrity with Android system…"
                        : "Memverifikasi integritas APK bersama sistem Android…"));

                session.commit(statusSender.getIntentSender());
                session.close();
                session = null;
            } catch (SecurityException se) {
                safeAbandon(session);
                MAIN.post(() -> callback.onFinished(false, en
                        ? "Installation blocked by Android security policy or missing permission."
                        : "Instalasi diblokir oleh kebijakan keamanan sistem Android atau izin belum diberikan."));
            } catch (Exception e) {
                safeAbandon(session);
                String detail = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                MAIN.post(() -> callback.onFinished(false, en
                        ? "Failed to install APK: " + detail
                        : "Gagal memulai instalasi APK: " + detail));
            }
        });
    }

    public static String mapStatusCodeToUserMessage(int status, String rawSystemMessage, boolean en) {
        String lowerSys = rawSystemMessage != null ? rawSystemMessage.toLowerCase(Locale.US) : "";
        if (status == PackageInstaller.STATUS_SUCCESS) {
            return en
                    ? "Application installed successfully."
                    : "Aplikasi berhasil dipasang dengan aman.";
        }
        if (status == PackageInstaller.STATUS_FAILURE_BLOCKED) {
            return en
                    ? "Installation was blocked by Android security or Google Play Protect."
                    : "Instalasi diblokir oleh sistem keamanan Android / Google Play Protect.";
        }
        if (status == PackageInstaller.STATUS_FAILURE_CONFLICT) {
            return en
                    ? "Signature mismatch or conflict with an already installed application."
                    : "Signature tidak cocok atau konflik dengan aplikasi yang sudah terpasang.";
        }
        if (status == PackageInstaller.STATUS_FAILURE_INCOMPATIBLE) {
            return en
                    ? "Device Android version or hardware ABI is incompatible with this APK."
                    : "Versi Android atau arsitektur perangkat tidak kompatibel dengan APK ini.";
        }
        if (status == PackageInstaller.STATUS_FAILURE_INVALID) {
            return en
                    ? "Invalid or corrupted APK package."
                    : "APK tidak valid atau file APK rusak.";
        }
        if (status == PackageInstaller.STATUS_FAILURE_STORAGE) {
            return en
                    ? "Insufficient device storage space to install this APK."
                    : "Ruang penyimpanan tidak mencukupi untuk memasang aplikasi ini.";
        }
        if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
            return en
                    ? "Installation was cancelled."
                    : "Instalasi dibatalkan oleh pengguna atau sistem.";
        }
        if (lowerSys.contains("signatures_do_not_match") || lowerSys.contains("update_incompatible")) {
            return en
                    ? "Signature mismatch with existing app."
                    : "Signature tidak cocok dengan aplikasi yang sudah terpasang.";
        }
        if (lowerSys.contains("insufficient_storage")) {
            return en
                    ? "Insufficient device storage space."
                    : "Ruang penyimpanan tidak mencukupi.";
        }
        if (lowerSys.contains("older_sdk") || lowerSys.contains("newer_sdk")) {
            return en
                    ? "Incompatible Android version."
                    : "Versi Android tidak kompatibel.";
        }
        String suffix = (rawSystemMessage != null && !rawSystemMessage.trim().isEmpty())
                ? (" (" + rawSystemMessage.trim() + ")")
                : "";
        return (en ? "Installation failed" : "Pemasangan aplikasi gagal") + suffix;
    }

    private static void safeAbandon(PackageInstaller.Session session) {
        if (session == null) return;
        try {
            session.abandon();
        } catch (Exception ignored) {
        }
        try {
            session.close();
        } catch (Exception ignored) {
        }
    }

    private static void safeUnregister(Context context, BroadcastReceiver receiver) {
        if (context == null || receiver == null) return;
        try {
            context.unregisterReceiver(receiver);
        } catch (Exception ignored) {
        }
    }
}
