package com.alfadesk.artdroid.apps;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import com.alfadesk.artdroid.FileManager;
import com.alfadesk.artdroid.R;
import com.alfadesk.artdroid.installer.ApkInstallerManager;
import com.alfadesk.artdroid.installer.ApkSecurityInspector;
import com.alfadesk.artdroid.utils.ConfigManager;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class AppInstallerView {

    public static View create(Context context, BuiltInAppFactory.AppHostBridge bridge) {
        return create(context, bridge, null);
    }

    public static View create(Context context, BuiltInAppFactory.AppHostBridge bridge, String initialApkPath) {
        FileManager fm = new FileManager(context);
        ExecutorService exec = Executors.newSingleThreadExecutor();
        Handler main = new Handler(Looper.getMainLooper());
        boolean en = isEnglishUi(context);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(color(context, R.color.art_window_bg));
        root.setPadding(dp(context, 12), dp(context, 12), dp(context, 12), dp(context, 12));

        // Top toolbar
        LinearLayout top = new LinearLayout(context);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundResource(R.drawable.bg_win11_card);
        top.setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 10));
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.bottomMargin = dp(context, 8);
        top.setLayoutParams(tLp);

        ImageView headerIcon = new ImageView(context);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(dp(context, 28), dp(context, 28));
        hLp.setMarginEnd(dp(context, 10));
        headerIcon.setLayoutParams(hLp);
        headerIcon.setImageResource(R.drawable.ic_app_installer);
        top.addView(headerIcon);

        TextView tvStatus = new TextView(context);
        tvStatus.setText(context.getString(R.string.installer_scanning));
        tvStatus.setTextSize(12.5f);
        tvStatus.setTypeface(null, android.graphics.Typeface.BOLD);
        tvStatus.setTextColor(color(context, R.color.art_text_primary));
        tvStatus.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(tvStatus);

        Button btnPerm = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            boolean allowed = ApkInstallerManager.canRequestPackageInstalls(context);
            btnPerm = makeBtn(context,
                    context.getString(allowed ? R.string.installer_sources_allowed : R.string.installer_sources_grant),
                    !allowed);
            LinearLayout.LayoutParams pLp = (LinearLayout.LayoutParams) btnPerm.getLayoutParams();
            pLp.setMarginEnd(dp(context, 6));
            btnPerm.setLayoutParams(pLp);
            btnPerm.setOnClickListener(v -> {
                if (!ApkInstallerManager.openUnknownAppSourcesSettings(context)) {
                    Toast.makeText(context, R.string.installer_sources_hint, Toast.LENGTH_SHORT).show();
                }
            });
            top.addView(btnPerm);
        }

        Button btnScan = makeBtn(context, context.getString(R.string.installer_rescan), true);
        top.addView(btnScan);
        root.addView(top);

        // Active PackageInstaller status & progress banner
        LinearLayout installBanner = new LinearLayout(context);
        installBanner.setOrientation(LinearLayout.VERTICAL);
        installBanner.setBackgroundResource(R.drawable.bg_win11_card);
        installBanner.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.bottomMargin = dp(context, 8);
        installBanner.setLayoutParams(bLp);
        installBanner.setVisibility(View.GONE);

        TextView tvBannerTitle = new TextView(context);
        tvBannerTitle.setTextSize(12.5f);
        tvBannerTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        tvBannerTitle.setTextColor(color(context, R.color.art_text_primary));
        installBanner.addView(tvBannerTitle);

        ProgressBar progressBar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 6));
        pbLp.topMargin = dp(context, 6);
        pbLp.bottomMargin = dp(context, 6);
        progressBar.setLayoutParams(pbLp);
        installBanner.addView(progressBar);

        TextView tvBannerMsg = new TextView(context);
        tvBannerMsg.setTextSize(11.5f);
        tvBannerMsg.setTextColor(color(context, R.color.art_text_secondary));
        installBanner.addView(tvBannerMsg);
        root.addView(installBanner);

        // Scrollable APK list
        ScrollView scroll = new ScrollView(context);
        scroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout listContainer = new LinearLayout(context);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listContainer);
        root.addView(scroll);

        final Button permButtonRef = btnPerm;

        ApkInstallerManager.InstallCallback installUiCallback = new ApkInstallerManager.InstallCallback() {
            @Override
            public void onProgress(int percent, String statusMessage) {
                installBanner.setVisibility(View.VISIBLE);
                progressBar.setVisibility(View.VISIBLE);
                progressBar.setIndeterminate(false);
                progressBar.setProgress(percent);
                tvBannerMsg.setTextColor(color(context, R.color.art_text_secondary));
                tvBannerMsg.setText(statusMessage);
            }

            @Override
            public void onAwaitingUserOrSecurity(String statusMessage) {
                installBanner.setVisibility(View.VISIBLE);
                progressBar.setVisibility(View.VISIBLE);
                progressBar.setIndeterminate(true);
                tvBannerMsg.setTextColor(color(context, R.color.art_accent));
                tvBannerMsg.setText(statusMessage);
            }

            @Override
            public void onFinished(boolean success, String statusMessage) {
                installBanner.setVisibility(View.VISIBLE);
                progressBar.setIndeterminate(false);
                progressBar.setVisibility(View.GONE);
                tvBannerMsg.setTextColor(success ? Color.parseColor("#16A34A") : Color.parseColor("#DC2626"));
                tvBannerMsg.setText(statusMessage);
                Toast.makeText(context, statusMessage, Toast.LENGTH_LONG).show();
            }
        };

        Runnable[] scanRef = new Runnable[1];

        Runnable refreshPermBtn = () -> {
            if (permButtonRef != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                boolean allowed = ApkInstallerManager.canRequestPackageInstalls(context);
                permButtonRef.setText(context.getString(
                        allowed ? R.string.installer_sources_allowed : R.string.installer_sources_grant));
                permButtonRef.setBackgroundResource(allowed ? R.drawable.bg_button_subtle : R.drawable.bg_button_primary);
                permButtonRef.setTextColor(allowed ? color(context, R.color.art_text_primary) : 0xFFFFFFFF);
            }
        };

        ReportAction startInstallFlow = report -> {
            tvBannerTitle.setText(report.appLabel + " (v" + report.versionName + ")");
            ApkInstallerManager.installApk(context, report, installUiCallback);
        };

        scanRef[0] = () -> {
            refreshPermBtn.run();
            tvStatus.setText(context.getString(R.string.installer_scanning));
            listContainer.removeAllViews();
            exec.execute(() -> {
                List<FileManager.FileNode> apks = fm.findApkFiles(fm.getRootDirectory(), 4);
                List<ApkSecurityInspector.ApkReport> reports = new ArrayList<>();
                for (FileManager.FileNode node : apks) {
                    if (node.localFile != null) {
                        reports.add(ApkSecurityInspector.inspect(context, node.localFile, en));
                    }
                }
                main.post(() -> {
                    listContainer.removeAllViews();
                    tvStatus.setText(context.getString(R.string.installer_found_count, reports.size()));
                    if (reports.isEmpty()) {
                        LinearLayout empty = new LinearLayout(context);
                        empty.setOrientation(LinearLayout.VERTICAL);
                        empty.setGravity(Gravity.CENTER);
                        empty.setPadding(dp(context, 20), dp(context, 40), dp(context, 20), dp(context, 40));

                        TextView tvEmpty = new TextView(context);
                        tvEmpty.setText(R.string.installer_empty_msg);
                        tvEmpty.setGravity(Gravity.CENTER);
                        tvEmpty.setTextSize(12.5f);
                        tvEmpty.setTextColor(color(context, R.color.art_text_secondary));
                        empty.addView(tvEmpty);

                        Button btnOpenDownloads = makeBtn(context, context.getString(R.string.installer_open_downloads), true);
                        LinearLayout.LayoutParams dLp = (LinearLayout.LayoutParams) btnOpenDownloads.getLayoutParams();
                        dLp.topMargin = dp(context, 12);
                        btnOpenDownloads.setLayoutParams(dLp);
                        btnOpenDownloads.setOnClickListener(v -> {
                            if (bridge != null) bridge.openFolderInExplorer("downloads");
                        });
                        empty.addView(btnOpenDownloads);
                        listContainer.addView(empty);
                        return;
                    }

                    for (ApkSecurityInspector.ApkReport report : reports) {
                        LinearLayout card = new LinearLayout(context);
                        card.setOrientation(LinearLayout.HORIZONTAL);
                        card.setGravity(Gravity.CENTER_VERTICAL);
                        card.setBackgroundResource(R.drawable.bg_win11_card);
                        card.setPadding(dp(context, 10), dp(context, 10), dp(context, 10), dp(context, 10));
                        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        cLp.bottomMargin = dp(context, 6);
                        card.setLayoutParams(cLp);

                        ImageView ivApk = new ImageView(context);
                        LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(context, 36), dp(context, 36));
                        iLp.setMarginEnd(dp(context, 10));
                        ivApk.setLayoutParams(iLp);
                        ivApk.setScaleType(ImageView.ScaleType.FIT_CENTER);
                        if (report.appIcon != null) {
                            ivApk.setImageDrawable(report.appIcon);
                        } else {
                            ivApk.setImageResource(R.drawable.ic_apk);
                        }
                        card.addView(ivApk);

                        LinearLayout metaCol = new LinearLayout(context);
                        metaCol.setOrientation(LinearLayout.VERTICAL);
                        metaCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                        LinearLayout titleRow = new LinearLayout(context);
                        titleRow.setOrientation(LinearLayout.HORIZONTAL);
                        titleRow.setGravity(Gravity.CENTER_VERTICAL);

                        TextView tvName = new TextView(context);
                        tvName.setText(report.appLabel != null && !report.appLabel.isEmpty() ? report.appLabel : report.fileName);
                        tvName.setTextSize(13f);
                        tvName.setTypeface(null, android.graphics.Typeface.BOLD);
                        tvName.setTextColor(color(context, R.color.art_text_primary));
                        tvName.setSingleLine(true);
                        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                        tvName.setLayoutParams(nLp);
                        titleRow.addView(tvName);

                        TextView badge = buildStatusBadge(context, report, en);
                        titleRow.addView(badge);
                        metaCol.addView(titleRow);

                        TextView tvMeta = new TextView(context);
                        String metaText = !report.canProceedToSystemInstaller()
                                ? report.errorTitle + " · " + report.formattedSize
                                : (report.packageName + " · v" + report.versionName + " · " + report.formattedSize);
                        tvMeta.setText(metaText);
                        tvMeta.setTextSize(11f);
                        tvMeta.setTextColor(report.canProceedToSystemInstaller()
                                ? color(context, R.color.art_text_secondary)
                                : Color.parseColor("#DC2626"));
                        tvMeta.setSingleLine(true);
                        metaCol.addView(tvMeta);

                        TextView tvSource = new TextView(context);
                        tvSource.setText(report.sourceLabel + (report.hasApkSigBlockV2OrV3 ? " · v2/v3 Signed" : ""));
                        tvSource.setTextSize(10.5f);
                        tvSource.setTextColor(color(context, R.color.art_text_secondary));
                        tvSource.setSingleLine(true);
                        metaCol.addView(tvSource);

                        card.addView(metaCol);

                        Button btnInspect = makeBtn(context,
                                context.getString(report.isUpdate
                                        ? R.string.installer_btn_update
                                        : R.string.installer_btn_install),
                                report.canProceedToSystemInstaller());
                        LinearLayout.LayoutParams btnLp = (LinearLayout.LayoutParams) btnInspect.getLayoutParams();
                        btnLp.setMarginStart(dp(context, 8));
                        btnInspect.setLayoutParams(btnLp);
                        btnInspect.setOnClickListener(v -> {
                            refreshPermBtn.run();
                            showInspectionDialog(context, report, en, () -> startInstallFlow.run(report));
                        });
                        card.addView(btnInspect);

                        card.setOnClickListener(v -> {
                            refreshPermBtn.run();
                            showInspectionDialog(context, report, en, () -> startInstallFlow.run(report));
                        });

                        listContainer.addView(card);
                    }
                });
            });
        };

        btnScan.setOnClickListener(v -> scanRef[0].run());
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) {
                exec.shutdownNow();
            }
        });

        scanRef[0].run();

        // If launched directly for a specific APK file from File Manager or Desktop, inspect immediately
        if (initialApkPath != null && !initialApkPath.trim().isEmpty()) {
            File targetApk = new File(initialApkPath.trim());
            if (targetApk.exists()) {
                exec.execute(() -> {
                    ApkSecurityInspector.ApkReport directReport = ApkSecurityInspector.inspect(context, targetApk, en);
                    main.post(() -> showInspectionDialog(context, directReport, en, () -> startInstallFlow.run(directReport)));
                });
            }
        }

        return root;
    }

    private interface ReportAction {
        void run(ApkSecurityInspector.ApkReport report);
    }

    private static TextView buildStatusBadge(Context context, ApkSecurityInspector.ApkReport report, boolean en) {
        TextView tv = new TextView(context);
        tv.setTextSize(9.5f);
        tv.setTypeface(null, android.graphics.Typeface.BOLD);
        tv.setPadding(dp(context, 6), dp(context, 2), dp(context, 6), dp(context, 2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(context, 6));
        lp.setMarginEnd(dp(context, 4));
        tv.setLayoutParams(lp);

        int bg;
        int fg;
        String text;
        if (!report.canProceedToSystemInstaller()) {
            bg = Color.argb(30, 220, 38, 38);
            fg = Color.parseColor("#DC2626");
            text = en ? "BLOCKED" : "DITOLAK";
        } else if (report.riskLevel == ApkSecurityInspector.RiskLevel.CAUTION) {
            bg = Color.argb(32, 217, 119, 6);
            fg = Color.parseColor("#D97706");
            text = en ? "CAUTION" : "PERINGATAN";
        } else if (report.isUpdate) {
            bg = Color.argb(30, 37, 99, 235);
            fg = Color.parseColor("#2563EB");
            text = en ? "UPDATE" : "PEMBARUAN";
        } else {
            bg = Color.argb(30, 22, 163, 74);
            fg = Color.parseColor("#16A34A");
            text = en ? "VERIFIED" : "TERVERIFIKASI";
        }
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(context, 6));
        d.setColor(bg);
        tv.setBackground(d);
        tv.setTextColor(fg);
        tv.setText(text);
        return tv;
    }

    private static void showInspectionDialog(Context context,
                                             ApkSecurityInspector.ApkReport report,
                                             boolean en,
                                             Runnable onConfirmedInstall) {
        StringBuilder details = new StringBuilder();
        details.append(en ? "Package: " : "Paket: ").append(report.packageName.isEmpty() ? "-" : report.packageName).append("\n");
        if (!report.versionName.isEmpty()) {
            details.append(en ? "Version: " : "Versi: ").append(report.versionName)
                    .append(" (").append(report.versionCode).append(")\n");
        }
        details.append(en ? "Size: " : "Ukuran: ").append(report.formattedSize).append("\n");
        details.append(en ? "Source: " : "Sumber: ").append(report.sourceLabel).append("\n");
        if (report.minSdkVersion > 0 || report.targetSdkVersion > 0) {
            details.append("Android SDK: ");
            if (report.minSdkVersion > 0) details.append("min ").append(report.minSdkVersion).append(" · ");
            details.append("target ").append(report.targetSdkVersion).append("\n");
        }
        details.append(en ? "Signature Scheme: " : "Skema Tanda Tangan: ")
                .append(report.hasApkSigBlockV2OrV3 ? "APK Signature v2/v3" : (report.hasValidSignature ? "v1 JAR" : "None"))
                .append("\n");
        if (!report.certSha256.isEmpty()) {
            String shortHash = report.certSha256.length() > 32
                    ? report.certSha256.substring(0, 32) + "…"
                    : report.certSha256;
            details.append("SHA-256: ").append(shortHash).append("\n");
        }
        if (report.isUpdate) {
            details.append("\n").append(en
                    ? "Installed version: v" + report.installedVersionName + " (" + report.installedVersionCode + ")"
                    : "Versi terpasang saat ini: v" + report.installedVersionName + " (" + report.installedVersionCode + ")");
            details.append(report.signatureMatchesInstalled
                    ? (en ? " — Signature matches." : " — Signature cocok.")
                    : (en ? " — SIGNATURE MISMATCH!" : " — SIGNATURE TIDAK COCOK!"));
            details.append("\n");
        }

        if (!report.canProceedToSystemInstaller()) {
            details.append("\n⚠ ").append(report.errorTitle).append("\n").append(report.errorDetail).append("\n");
        } else if (!report.securityFindings.isEmpty()) {
            details.append("\n").append(en ? "Security Notes:" : "Peringatan Keamanan:").append("\n");
            for (String w : report.securityFindings) {
                details.append("• ").append(w).append("\n");
            }
        } else {
            details.append("\n✓ ").append(en
                    ? "APK integrity, signature, and compatibility checks passed."
                    : "Pemeriksaan integritas APK, signature, dan kompatibilitas lulus.").append("\n");
        }

        details.append("\n").append(context.getString(R.string.installer_play_protect_note));

        AlertDialog.Builder builder = new AlertDialog.Builder(context)
                .setTitle(report.appLabel != null && !report.appLabel.isEmpty() ? report.appLabel : report.fileName)
                .setMessage(details.toString().trim())
                .setNegativeButton(R.string.cancel, null);

        if (report.canProceedToSystemInstaller()) {
            if (!ApkInstallerManager.canRequestPackageInstalls(context)) {
                builder.setPositiveButton(R.string.installer_sources_grant, (d, w) -> {
                    if (!ApkInstallerManager.openUnknownAppSourcesSettings(context)) {
                        Toast.makeText(context, R.string.installer_sources_hint, Toast.LENGTH_SHORT).show();
                    }
                });
            } else {
                int actionLabel = report.isUpdate ? R.string.installer_btn_update : R.string.installer_btn_install;
                builder.setPositiveButton(actionLabel, (d, w) -> onConfirmedInstall.run());
            }
        }
        builder.show();
    }

    private static boolean isEnglishUi(Context context) {
        String code = new ConfigManager(context).getLanguageCode();
        if ("en".equalsIgnoreCase(code)) return true;
        if ("id".equalsIgnoreCase(code)) return false;
        String sys = Locale.getDefault().getLanguage();
        return !"in".equalsIgnoreCase(sys) && !"id".equalsIgnoreCase(sys);
    }

    private static Button makeBtn(Context context, String text, boolean primary) {
        Button b = new Button(context);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(11f);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(context, 10), 0, dp(context, 10), 0);
        b.setBackgroundResource(primary ? R.drawable.bg_button_primary : R.drawable.bg_button_subtle);
        b.setTextColor(primary ? 0xFFFFFFFF : color(context, R.color.art_text_primary));
        b.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(context, 30)));
        return b;
    }

    private static int color(Context context, int resId) {
        return ContextCompat.getColor(context, resId);
    }

    private static int dp(Context context, int v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }
}
