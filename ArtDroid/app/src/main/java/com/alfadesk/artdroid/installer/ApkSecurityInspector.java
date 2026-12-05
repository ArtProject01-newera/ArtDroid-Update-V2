package com.alfadesk.artdroid.installer;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;

import com.alfadesk.artdroid.FileManager;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Inspects local APK installers prior to handing them to Android's official PackageInstaller:
 * validates ZIP/manifest integrity, storage availability, minSdk compatibility, signing certificates
 * (including APK Signing Scheme v2/v3 presence and installed-app signature conflicts), and
 * high-risk permission combinations without bypassing Android security or Google Play Protect.
 */
public class ApkSecurityInspector {

    public enum Status {
        VALID_INSTALL,
        VALID_UPDATE,
        CORRUPTED,
        INVALID_APK,
        UNSIGNED_OR_BAD_SIG,
        SIGNATURE_MISMATCH,
        INCOMPATIBLE_ANDROID,
        INSUFFICIENT_STORAGE
    }

    public enum RiskLevel {
        SAFE,
        CAUTION,
        BLOCKED
    }

    public static class ApkReport {
        public File apkFile;
        public String fileName = "";
        public String filePath = "";
        public String sourceLabel = "";
        public long fileSizeBytes;
        public String formattedSize = "";
        public Drawable appIcon;
        public String appLabel = "";
        public String packageName = "";
        public String versionName = "";
        public long versionCode;
        public int minSdkVersion;
        public int targetSdkVersion;
        public boolean isUpdate;
        public String installedVersionName = "";
        public long installedVersionCode;
        public boolean isDowngrade;
        public boolean hasValidSignature;
        public boolean hasApkSigBlockV2OrV3;
        public boolean signatureMatchesInstalled = true;
        public String certSha256 = "";
        public String certSubject = "";
        public boolean hasEnoughStorage = true;
        public long availableStorageBytes;
        public List<String> permissions = new ArrayList<>();
        public List<String> securityFindings = new ArrayList<>();
        public Status status = Status.INVALID_APK;
        public RiskLevel riskLevel = RiskLevel.BLOCKED;
        public String errorTitle = "";
        public String errorDetail = "";

        public boolean canProceedToSystemInstaller() {
            return status == Status.VALID_INSTALL || status == Status.VALID_UPDATE;
        }
    }

    public static ApkReport inspect(Context context, File apkFile, boolean en) {
        ApkReport report = new ApkReport();
        report.apkFile = apkFile;
        if (apkFile == null || !apkFile.exists() || !apkFile.isFile() || !apkFile.canRead()) {
            report.status = Status.INVALID_APK;
            report.riskLevel = RiskLevel.BLOCKED;
            report.errorTitle = en ? "Invalid APK file" : "APK tidak valid";
            report.errorDetail = en
                    ? "The APK file could not be read or no longer exists."
                    : "File APK tidak dapat dibaca atau sudah tidak tersedia.";
            return report;
        }

        report.fileName = apkFile.getName();
        report.filePath = apkFile.getAbsolutePath();
        report.fileSizeBytes = apkFile.length();
        report.formattedSize = FileManager.formatSize(report.fileSizeBytes);
        report.sourceLabel = deriveSourceLabel(apkFile, en);

        if (report.fileSizeBytes < 256) {
            report.status = Status.CORRUPTED;
            report.riskLevel = RiskLevel.BLOCKED;
            report.errorTitle = en ? "Corrupted APK" : "APK rusak";
            report.errorDetail = en
                    ? "File is too small to be a valid Android application package."
                    : "Ukuran file terlalu kecil untuk menjadi paket aplikasi Android yang valid.";
            return report;
        }

        // 1. Storage capacity check (require at least ~2.5x APK size or +32 MB headroom)
        long avail = queryAvailableDataBytes();
        report.availableStorageBytes = avail;
        long requiredBytes = Math.max(report.fileSizeBytes * 2L + (16L * 1024L * 1024L),
                report.fileSizeBytes + (32L * 1024L * 1024L));
        report.hasEnoughStorage = avail <= 0 || avail >= requiredBytes;
        if (!report.hasEnoughStorage) {
            report.status = Status.INSUFFICIENT_STORAGE;
            report.riskLevel = RiskLevel.BLOCKED;
            report.errorTitle = en ? "Insufficient storage" : "Ruang penyimpanan tidak mencukupi";
            report.errorDetail = en
                    ? "Available space (" + FileManager.formatSize(avail) + ") is below the safe installation threshold (" + FileManager.formatSize(requiredBytes) + ")."
                    : "Ruang tersedia (" + FileManager.formatSize(avail) + ") tidak cukup untuk memasang APK ini dengan aman (butuh ±" + FileManager.formatSize(requiredBytes) + ").";
            return report;
        }

        // 2. ZIP & archive structure integrity check
        if (!isZipIntegrityOk(apkFile)) {
            report.status = Status.CORRUPTED;
            report.riskLevel = RiskLevel.BLOCKED;
            report.errorTitle = en ? "Corrupted APK" : "APK rusak";
            report.errorDetail = en
                    ? "Archive integrity check failed. The APK may be incomplete, truncated, or damaged."
                    : "Pemeriksaan integritas arsip gagal. File APK mungkin terpotong, belum selesai diunduh, atau rusak.";
            return report;
        }

        report.hasApkSigBlockV2OrV3 = hasApkSigningBlockV2(apkFile);

        // 3. Parse PackageInfo with signatures & permissions
        PackageManager pm = context.getPackageManager();
        PackageInfo pkgInfo = loadArchivePackageInfo(pm, apkFile.getAbsolutePath());
        if (pkgInfo == null || pkgInfo.packageName == null || pkgInfo.packageName.trim().isEmpty()
                || pkgInfo.applicationInfo == null) {
            report.status = Status.INVALID_APK;
            report.riskLevel = RiskLevel.BLOCKED;
            report.errorTitle = en ? "Invalid APK" : "APK tidak valid";
            report.errorDetail = en
                    ? "Android PackageManager could not parse package manifest metadata."
                    : "Android PackageManager gagal membaca manifes paket aplikasi ini.";
            return report;
        }

        pkgInfo.applicationInfo.sourceDir = apkFile.getAbsolutePath();
        pkgInfo.applicationInfo.publicSourceDir = apkFile.getAbsolutePath();

        report.packageName = pkgInfo.packageName.trim();
        CharSequence lbl = pm.getApplicationLabel(pkgInfo.applicationInfo);
        report.appLabel = (lbl != null && lbl.length() > 0) ? lbl.toString().trim() : report.fileName;
        report.versionName = (pkgInfo.versionName != null && !pkgInfo.versionName.trim().isEmpty())
                ? pkgInfo.versionName.trim() : "1.0";
        report.versionCode = extractVersionCode(pkgInfo);
        report.targetSdkVersion = pkgInfo.applicationInfo.targetSdkVersion;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            report.minSdkVersion = pkgInfo.applicationInfo.minSdkVersion;
        } else {
            report.minSdkVersion = 0;
        }
        try {
            report.appIcon = pm.getApplicationIcon(pkgInfo.applicationInfo);
        } catch (Exception ignored) {
        }

        if (pkgInfo.requestedPermissions != null) {
            for (String p : pkgInfo.requestedPermissions) {
                if (p != null && !p.trim().isEmpty()) {
                    report.permissions.add(p.trim());
                }
            }
        }

        // 4. Android version compatibility check
        if (report.minSdkVersion > Build.VERSION.SDK_INT) {
            report.status = Status.INCOMPATIBLE_ANDROID;
            report.riskLevel = RiskLevel.BLOCKED;
            report.errorTitle = en ? "Incompatible Android version" : "Versi Android tidak kompatibel";
            report.errorDetail = en
                    ? "This APK requires Android API " + report.minSdkVersion + "+, while this device runs API " + Build.VERSION.SDK_INT + "."
                    : "APK ini membutuhkan Android API " + report.minSdkVersion + " ke atas, sedangkan perangkat Anda menggunakan API " + Build.VERSION.SDK_INT + ".";
            return report;
        }

        // 5. Extract and validate signing certificate(s)
        CertExtraction apkCerts = extractCertificates(pkgInfo);
        report.hasValidSignature = !apkCerts.sha256Digests.isEmpty();
        if (report.hasValidSignature) {
            report.certSha256 = apkCerts.sha256Digests.get(0);
            report.certSubject = apkCerts.primarySubject;
        }

        if (!report.hasValidSignature) {
            report.status = Status.UNSIGNED_OR_BAD_SIG;
            report.riskLevel = RiskLevel.BLOCKED;
            report.errorTitle = en ? "Invalid or missing signature" : "APK tidak valid / tidak bertanda tangan";
            report.errorDetail = en
                    ? "No valid X.509 signing certificate was found inside this APK. Android will reject unsigned packages."
                    : "Tidak ditemukan sertifikat tanda tangan digital X.509 yang valid pada APK ini.";
            return report;
        }

        // 6. Check existing installation & signature consistency for updates
        PackageInfo installed = loadInstalledPackageInfo(pm, report.packageName);
        if (installed != null) {
            report.isUpdate = true;
            report.installedVersionName = installed.versionName != null ? installed.versionName : "";
            report.installedVersionCode = extractVersionCode(installed);
            report.isDowngrade = report.versionCode > 0 && report.installedVersionCode > 0
                    && report.versionCode < report.installedVersionCode;

            CertExtraction installedCerts = extractCertificates(installed);
            report.signatureMatchesInstalled = doSignaturesMatch(apkCerts.sha256Digests, installedCerts.sha256Digests);
            if (!report.signatureMatchesInstalled) {
                report.status = Status.SIGNATURE_MISMATCH;
                report.riskLevel = RiskLevel.BLOCKED;
                report.errorTitle = en ? "Signature mismatch" : "Signature tidak cocok";
                report.errorDetail = en
                        ? "This APK is signed with a different certificate than the currently installed \"" + report.appLabel + "\". Android blocks updates with mismatched signatures."
                        : "Sertifikat tanda tangan APK ini berbeda dari aplikasi \"" + report.appLabel + "\" yang sudah terpasang. Sistem Android akan menolak pembaruan dengan signature berbeda.";
                return report;
            }
        }

        // 7. Evaluate security warnings (transparent, never bypasses Play Protect)
        boolean debuggable = (pkgInfo.applicationInfo.flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        report.securityFindings = evaluateSecurityFindings(
                pkgInfo.requestedPermissions,
                debuggable,
                report.hasApkSigBlockV2OrV3,
                report.targetSdkVersion,
                report.isDowngrade,
                en);

        report.status = report.isUpdate ? Status.VALID_UPDATE : Status.VALID_INSTALL;
        report.riskLevel = report.securityFindings.isEmpty() ? RiskLevel.SAFE : RiskLevel.CAUTION;
        return report;
    }

    private static PackageInfo loadArchivePackageInfo(PackageManager pm, String apkPath) {
        try {
            int flags = PackageManager.GET_PERMISSIONS;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageInfo info = pm.getPackageArchiveInfo(apkPath, flags | PackageManager.GET_SIGNING_CERTIFICATES);
                if (info != null && info.signingInfo != null) {
                    return info;
                }
                @SuppressWarnings("deprecation")
                PackageInfo fallback = pm.getPackageArchiveInfo(apkPath, flags | PackageManager.GET_SIGNATURES);
                return fallback != null ? fallback : info;
            } else {
                @SuppressWarnings("deprecation")
                PackageInfo info = pm.getPackageArchiveInfo(apkPath, flags | PackageManager.GET_SIGNATURES);
                return info;
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static PackageInfo loadInstalledPackageInfo(PackageManager pm, String packageName) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageInfo info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES);
                if (info != null && info.signingInfo != null) {
                    return info;
                }
                @SuppressWarnings("deprecation")
                PackageInfo fallback = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES);
                return fallback != null ? fallback : info;
            } else {
                @SuppressWarnings("deprecation")
                PackageInfo info = pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES);
                return info;
            }
        } catch (PackageManager.NameNotFoundException notFound) {
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private static long extractVersionCode(PackageInfo info) {
        if (info == null) return 0L;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return info.getLongVersionCode();
        }
        @SuppressWarnings("deprecation")
        long legacy = info.versionCode;
        return legacy;
    }

    private static class CertExtraction {
        final List<String> sha256Digests = new ArrayList<>();
        String primarySubject = "";
    }

    private static CertExtraction extractCertificates(PackageInfo info) {
        CertExtraction out = new CertExtraction();
        if (info == null) return out;
        Signature[] rawSigs = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && info.signingInfo != null) {
            SigningInfo si = info.signingInfo;
            rawSigs = si.hasMultipleSigners() ? si.getApkContentsSigners() : si.getSigningCertificateHistory();
            if (rawSigs == null || rawSigs.length == 0) {
                rawSigs = si.getApkContentsSigners();
            }
        }
        if ((rawSigs == null || rawSigs.length == 0)) {
            @SuppressWarnings("deprecation")
            Signature[] legacy = info.signatures;
            rawSigs = legacy;
        }
        if (rawSigs == null || rawSigs.length == 0) return out;

        try {
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            for (Signature sig : rawSigs) {
                if (sig == null) continue;
                byte[] bytes = sig.toByteArray();
                if (bytes == null || bytes.length == 0) continue;
                X509Certificate cert = (X509Certificate) cf.generateCertificate(new ByteArrayInputStream(bytes));
                if (cert == null) continue;
                String hex = computeSha256Hex(cert.getEncoded());
                if (!hex.isEmpty() && !out.sha256Digests.contains(hex)) {
                    out.sha256Digests.add(hex);
                }
                if (out.primarySubject.isEmpty() && cert.getSubjectX500Principal() != null) {
                    out.primarySubject = cert.getSubjectX500Principal().getName();
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static boolean doSignaturesMatch(List<String> apkCerts, List<String> installedCerts) {
        if (apkCerts == null || installedCerts == null || apkCerts.isEmpty() || installedCerts.isEmpty()) {
            return false;
        }
        for (String digest : apkCerts) {
            if (installedCerts.contains(digest)) {
                return true;
            }
        }
        return false;
    }

    public static String computeSha256Hex(byte[] data) {
        if (data == null || data.length == 0) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(data);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < digest.length; i++) {
                if (i > 0) sb.append(':');
                sb.append(String.format(Locale.US, "%02X", digest[i] & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Checks ZIP structure integrity, verifying AndroidManifest.xml and compiled DEX/resources
     * can be opened cleanly without ZIP header corruption or EOF truncation.
     */
    public static boolean isZipIntegrityOk(File file) {
        if (file == null || !file.exists() || !file.isFile()) return false;
        try (ZipFile zf = new ZipFile(file)) {
            ZipEntry manifest = zf.getEntry("AndroidManifest.xml");
            if (manifest == null || manifest.getSize() <= 0) {
                return false;
            }
            byte[] buf = new byte[512];
            try (InputStream is = zf.getInputStream(manifest)) {
                int read = is.read(buf);
                if (read <= 0) return false;
            }
            boolean hasCodeOrResources = false;
            Enumeration<? extends ZipEntry> entries = zf.entries();
            int checked = 0;
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                if (e.getSize() < 0) return false;
                String name = e.getName();
                if ("classes.dex".equals(name) || "resources.arsc".equals(name)) {
                    hasCodeOrResources = true;
                }
                checked++;
            }
            return checked > 0 && hasCodeOrResources;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Detects presence of the official Android APK Signing Block ("APK Sig Block 42") immediately
     * preceding the ZIP Central Directory, indicating APK Signature Scheme v2 / v3 support.
     */
    public static boolean hasApkSigningBlockV2(File file) {
        if (file == null || !file.exists() || file.length() < 64) return false;
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            long len = raf.length();
            int maxSearch = (int) Math.min(len, 65536L + 22L);
            byte[] tail = new byte[maxSearch];
            raf.seek(len - maxSearch);
            raf.readFully(tail);

            int eocdIdx = -1;
            for (int i = tail.length - 22; i >= 0; i--) {
                if ((tail[i] & 0xFF) == 0x50
                        && (tail[i + 1] & 0xFF) == 0x4B
                        && (tail[i + 2] & 0xFF) == 0x05
                        && (tail[i + 3] & 0xFF) == 0x06) {
                    eocdIdx = i;
                    break;
                }
            }
            if (eocdIdx < 0) return false;

            ByteBuffer bb = ByteBuffer.wrap(tail, eocdIdx + 16, 4).order(ByteOrder.LITTLE_ENDIAN);
            long cdOffset = bb.getInt() & 0xFFFFFFFFL;
            if (cdOffset < 32 || cdOffset > len) return false;

            byte[] magic = new byte[16];
            raf.seek(cdOffset - 16L);
            raf.readFully(magic);
            String ascii = new String(magic, java.nio.charset.StandardCharsets.US_ASCII);
            return "APK Sig Block 42".equals(ascii);
        } catch (Exception ignored) {
            return false;
        }
    }

    public static List<String> evaluateSecurityFindings(String[] requestedPermissions,
                                                        boolean isDebuggable,
                                                        boolean hasV2Sig,
                                                        int targetSdk,
                                                        boolean isDowngrade,
                                                        boolean en) {
        List<String> warnings = new ArrayList<>();
        if (!hasV2Sig) {
            warnings.add(en
                    ? "Uses legacy v1 JAR signature only (missing APK Signing Scheme v2/v3)."
                    : "Hanya memakai signature v1 lama (belum mendukung APK Signing Scheme v2/v3).");
        }
        if (isDebuggable) {
            warnings.add(en
                    ? "Debuggable build (android:debuggable=true) — verify this is an intended test APK."
                    : "Paket mode debug (debuggable=true) — pastikan berasal dari sumber terpercaya.");
        }
        if (targetSdk > 0 && targetSdk < 26) {
            warnings.add(en
                    ? "Targets older Android API " + targetSdk + " with looser background/permission protections."
                    : "Menargetkan Android API lama (" + targetSdk + ") tanpa perlindungan izin modern.");
        }
        if (isDowngrade) {
            warnings.add(en
                    ? "APK version code is lower than the currently installed version (downgrade may fail)."
                    : "Versi APK lebih rendah dari yang terpasang saat ini (downgrade dapat ditolak Android).");
        }

        boolean hasDeviceAdmin = false;
        boolean hasAccessibility = false;
        boolean hasSms = false;
        boolean hasOverlay = false;
        boolean hasInstallOthers = false;
        boolean hasAllFiles = false;

        if (requestedPermissions != null) {
            for (String p : requestedPermissions) {
                if (p == null) continue;
                if (p.contains("BIND_DEVICE_ADMIN")) hasDeviceAdmin = true;
                else if (p.contains("BIND_ACCESSIBILITY_SERVICE")) hasAccessibility = true;
                else if (p.endsWith(".READ_SMS") || p.endsWith(".RECEIVE_SMS") || p.endsWith(".SEND_SMS")) hasSms = true;
                else if (p.endsWith(".SYSTEM_ALERT_WINDOW")) hasOverlay = true;
                else if (p.endsWith(".REQUEST_INSTALL_PACKAGES")) hasInstallOthers = true;
                else if (p.endsWith(".MANAGE_EXTERNAL_STORAGE")) hasAllFiles = true;
            }
        }

        if (hasDeviceAdmin) {
            warnings.add(en
                    ? "Requests Device Administrator privileges (can lock/wipe device if granted)."
                    : "Meminta izin Administrator Perangkat (dapat mengontrol kunci/reset bila diaktifkan).");
        }
        if (hasAccessibility) {
            warnings.add(en
                    ? "Declares Accessibility Service access (can observe screen content and taps if enabled)."
                    : "Meminta layanan Aksesibilitas (dapat membaca tampilan layar bila diaktifkan pengguna).");
        }
        if (hasSms) {
            warnings.add(en
                    ? "Requests SMS read/receive permissions."
                    : "Meminta izin membaca atau menerima pesan SMS.");
        }
        if (hasOverlay && hasInstallOthers) {
            warnings.add(en
                    ? "Combines screen overlay and package install request permissions."
                    : "Menggabungkan izin overlay layar dan permintaan instalasi paket APK lain.");
        } else if (hasAllFiles) {
            warnings.add(en
                    ? "Requests full device file storage access (All Files)."
                    : "Meminta izin akses penuh ke seluruh file penyimpanan perangkat.");
        }
        return warnings;
    }

    public static String deriveSourceLabel(File file, boolean en) {
        if (file == null) return en ? "Unknown source" : "Sumber tidak diketahui";
        String path = file.getAbsolutePath().toLowerCase(Locale.US);
        if (path.contains("/download")) return en ? "Device Downloads folder" : "Folder Downloads perangkat";
        if (path.contains("/documents")) return en ? "Device Documents folder" : "Folder Documents perangkat";
        if (path.contains("/bluetooth")) return en ? "Bluetooth received files" : "File kiriman Bluetooth";
        if (path.contains("/whatsapp") || path.contains("/telegram")) {
            return en ? "Messaging app media folder" : "Folder media aplikasi pesan";
        }
        if (path.contains("/storage/emulated")) return en ? "Internal shared storage" : "Penyimpanan internal perangkat";
        if (path.contains("/storage/")) return en ? "External / SD Card storage" : "Penyimpanan eksternal / SD Card";
        return en ? "Local application storage" : "Penyimpanan lokal perangkat";
    }

    private static long queryAvailableDataBytes() {
        try {
            File dataDir = Environment.getDataDirectory();
            if (dataDir == null) return -1L;
            StatFs stat = new StatFs(dataDir.getAbsolutePath());
            return stat.getAvailableBytes();
        } catch (Exception ignored) {
            return -1L;
        }
    }
}
