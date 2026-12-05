package com.alfadesk.artdroid;

import android.content.pm.PackageInstaller;

import com.alfadesk.artdroid.ai.AiApiClient;
import com.alfadesk.artdroid.ai.AiCommandExecutor;
import com.alfadesk.artdroid.apps.CalculatorView;
import com.alfadesk.artdroid.installer.ApkInstallerManager;
import com.alfadesk.artdroid.installer.ApkSecurityInspector;
import com.alfadesk.artdroid.model.AiMessage;
import com.alfadesk.artdroid.model.AiSession;
import com.alfadesk.artdroid.model.AppEntry;
import com.alfadesk.artdroid.model.DesktopItem;
import com.alfadesk.artdroid.model.RecycleBinEntry;
import com.alfadesk.artdroid.model.WebAppEntry;
import com.alfadesk.artdroid.settings.SettingsCategory;
import com.alfadesk.artdroid.utils.ConfigManager;
import com.alfadesk.artdroid.utils.DisplayProfileHelper;
import com.alfadesk.artdroid.utils.ThemeHelper;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class ArtDroidUnitTest {

    @Test
    public void calculatorEvaluatesArithmeticCorrectly() {
        assertEquals(14.0, CalculatorView.evaluateExpression("2+3*4"), 0.0001);
        assertEquals(20.0, CalculatorView.evaluateExpression("(2+3)*4"), 0.0001);
        assertEquals("25", CalculatorView.formatResult(CalculatorView.evaluateExpression("100/4")));
    }

    @Test
    public void desktopItemSerializesAndDeserializesCleanly() throws Exception {
        DesktopItem folder = DesktopItem.createFolder("Work", 2, 3, 1);
        folder.children.add(DesktopItem.createBuiltin("Notes", "notes", 0, 0, 1));
        folder.children.add(DesktopItem.createWeb("Google", "https://www.google.com", 0, 0, 1));
        folder.children.add(DesktopItem.createPreset("Google Chrome", "chrome", 0, 0, 1));

        JSONObject json = folder.toJson();
        DesktopItem restored = DesktopItem.fromJson(json);

        assertEquals(DesktopItem.TYPE_FOLDER, restored.type);
        assertEquals("Work", restored.title);
        assertEquals(2, restored.gridCol);
        assertEquals(3, restored.gridRow);
        assertEquals(1, restored.workspaceIndex);
        assertEquals(3, restored.children.size());
        assertEquals("Notes", restored.children.get(0).title);
        assertEquals("https://www.google.com", restored.children.get(1).url);
        assertEquals(DesktopItem.TYPE_PRESET, restored.children.get(2).type);
        assertEquals("chrome", restored.children.get(2).presetKey);
        assertEquals("preset:chrome", restored.children.get(2).getShortcutDedupeKey());
    }

    @Test
    public void widgetDesktopItemsPreserveNoteTextAndType() throws Exception {
        DesktopItem note = DesktopItem.createNoteWidget("Meeting 14:00", 3, 1, 2);
        DesktopItem tools = DesktopItem.createToolsWidget(4, 2, 2);

        DesktopItem restoredNote = DesktopItem.fromJson(note.toJson());
        DesktopItem restoredTools = DesktopItem.fromJson(tools.toJson());

        assertEquals(DesktopItem.TYPE_WIDGET_NOTE, restoredNote.type);
        assertEquals("Meeting 14:00", restoredNote.noteText);
        assertEquals(2, restoredNote.workspaceIndex);
        assertEquals(DesktopItem.TYPE_WIDGET_TOOLS, restoredTools.type);
    }

    @Test
    public void webAppEntryRoundTripsJson() throws Exception {
        WebAppEntry entry = new WebAppEntry("GitHub", "https://github.com", true, false);
        WebAppEntry restored = WebAppEntry.fromJson(entry.toJson());

        assertEquals("GitHub", restored.name);
        assertEquals("https://github.com", restored.url);
        assertTrue(restored.desktopMode);
        assertFalse(restored.openFloating);
    }

    @Test
    public void displayProfilesExposeExpectedKeys() {
        assertEquals("auto", DisplayProfileHelper.PROFILE_AUTO);
        assertEquals("phone_compact", DisplayProfileHelper.PROFILE_PHONE_COMPACT);
        assertEquals("phone_standard", DisplayProfileHelper.PROFILE_PHONE_STANDARD);
        assertEquals("tablet_hd", DisplayProfileHelper.PROFILE_TABLET_HD);
        assertEquals("desktop_pc", DisplayProfileHelper.PROFILE_DESKTOP_PC);
        assertEquals(1.0f, DisplayProfileHelper.getFontMultiplier(null), 0.001f);
    }

    @Test
    public void appEntryGeneratesConsistentUniqueKeys() {
        AppEntry builtin = AppEntry.builtin("Calculator", "calculator");
        assertTrue(builtin.isBuiltin);
        assertEquals("builtin:calculator", builtin.getUniqueKey());

        AppEntry preset = AppEntry.externalPreset("Google Chrome", "chrome");
        assertTrue(preset.isExternalPreset);
        assertFalse(preset.isResolvedExternal());
        assertEquals("preset:chrome", preset.getUniqueKey());

        AppEntry ext = new AppEntry("Sample", "com.example.app", "com.example.app.MainActivity");
        assertEquals("com.example.app/com.example.app.MainActivity", ext.getUniqueKey());
        assertEquals("Sample", ext.originalLabel);
        ext.label = "Custom Sample";
        assertEquals("Sample", ext.originalLabel);
    }

    @Test
    public void hyperDroidCatalogReplacesOldDefaultsWithExactTwentyTwoApps() {
        List<AppEntry> catalog = AppManager.buildHyperDroidDefaultCatalog();
        assertEquals(22, catalog.size());

        Set<String> keys = new HashSet<>();
        Set<String> labels = new HashSet<>();
        for (AppEntry e : catalog) {
            keys.add(e.getUniqueKey());
            labels.add(e.label);
            assertFalse(ConfigManager.isRemovedLegacyAppKey(e.getUniqueKey()));
        }

        List<String> expectedLabels = Arrays.asList(
                "This PC", "File Explorer", "Settings", "Control Panel", "Recycle Bin", "App Installer",
                "Google Chrome", "Browser", "Google Search",
                "Photos", "Music", "Video Player", "Camera",
                "Calculator", "Calendar", "Clock", "Notes", "File Manager",
                "Task Manager", "System Information", "Downloads", "Gallery"
        );
        for (String expected : expectedLabels) {
            assertTrue("Missing HyperDroid app: " + expected, labels.contains(expected));
        }

        assertFalse(keys.contains("builtin:webapp_manager"));
        assertFalse(keys.contains("builtin:pdf"));
        assertFalse(keys.contains("builtin:text_editor"));

        List<DesktopItem> desktopDefaults = MainActivity.buildHyperDroidDesktopShortcuts();
        assertEquals(22, desktopDefaults.size());
        for (String pinned : ConfigManager.getDefaultPinnedAppKeys()) {
            assertFalse(ConfigManager.isRemovedLegacyAppKey(pinned));
        }
    }

    @Test
    public void recycleBinEntryRoundTripsDesktopAndFileItems() throws Exception {
        DesktopItem item = DesktopItem.createBuiltin("Notes", "notes", 1, 2, 0);
        RecycleBinEntry trashShortcut = RecycleBinEntry.fromDesktopItem(item);
        RecycleBinEntry restoredShortcut = RecycleBinEntry.fromJson(trashShortcut.toJson());
        assertEquals(RecycleBinEntry.KIND_DESKTOP, restoredShortcut.kind);
        assertEquals("Notes", restoredShortcut.title);
        assertFalse(restoredShortcut.desktopItemJson.isEmpty());

        RecycleBinEntry trashFile = RecycleBinEntry.fromLocalFile("doc.txt", "/sdcard/doc.txt", "/data/trash/doc.txt", 2048);
        RecycleBinEntry restoredFile = RecycleBinEntry.fromJson(trashFile.toJson());
        assertEquals(RecycleBinEntry.KIND_FILE, restoredFile.kind);
        assertEquals("doc.txt", restoredFile.title);
        assertEquals(2048L, restoredFile.sizeBytes);
    }

    @Test
    public void fileManagerFormatsByteSizes() {
        assertEquals("512 B", FileManager.formatSize(512));
        assertEquals("1.0 KB", FileManager.formatSize(1024));
        assertEquals("1.0 MB", FileManager.formatSize(1024 * 1024));
    }

    @Test
    public void themeHelperResolvesDistinctLightAndDarkAccents() {
        assertEquals(8, ThemeHelper.ACCENT_KEYS.length);
        for (String key : ThemeHelper.ACCENT_KEYS) {
            int light = ThemeHelper.resolveAccentColor(key, false);
            int dark = ThemeHelper.resolveAccentColor(key, true);
            assertNotEquals(light, dark);
        }
        assertEquals(0xFF0078D4, ThemeHelper.resolveAccentColor("unknown", false));
        assertEquals(0xFF60CDFF, ThemeHelper.resolveAccentColor("unknown", true));
        assertTrue(ThemeHelper.isDarkModeValue(null, 2));
        assertFalse(ThemeHelper.isDarkModeValue(null, 1));
        assertFalse(ThemeHelper.isDarkModeValue(null, 0));
    }

    @Test
    public void settingsCategoriesCoverAllSeventeenSectionsAndSearchIndex() {
        assertEquals(17, SettingsCategory.values().length);
        SettingsCategory[] nav = SettingsCategory.getMainNavCategories();
        SettingsCategory[] homeGrid = SettingsCategory.getHomeGridCategories();
        assertEquals(16, nav.length);
        assertEquals(16, homeGrid.length);

        Set<SettingsCategory> combined = new HashSet<>(Arrays.asList(nav));
        combined.add(SettingsCategory.ABOUT);
        assertEquals(17, combined.size());

        List<SettingsCategory.SearchEntry> entries = SettingsCategory.buildSearchIndex();
        assertTrue(entries.size() >= 40);
    }

    @Test
    public void defaultTaskbarPinsMatchHyperDroidSequenceWithoutDuplicates() {
        List<String> defaults = ConfigManager.getDefaultPinnedAppKeys();
        List<String> expected = Arrays.asList(
                "builtin:this_pc",
                "builtin:file_manager",
                "builtin:browser",
                "preset:chrome",
                "preset:google_search",
                "preset:gallery",
                "builtin:photos",
                "builtin:music",
                "builtin:notes",
                "builtin:downloads",
                "builtin:settings"
        );
        assertEquals(expected, defaults);
        assertEquals(defaults.size(), new HashSet<>(defaults).size());
        for (String key : defaults) {
            assertFalse(ConfigManager.isRemovedLegacyAppKey(key));
        }
    }

    @Test
    public void configKeyHelpersDeduplicateReorderAndPrependRecentSafely() {
        List<String> raw = Arrays.asList(
                "builtin:this_pc", "", null, "builtin:this_pc",
                "builtin:webapp_manager", "builtin:browser", "preset:chrome", "builtin:browser"
        );
        List<String> deduped = ConfigManager.deduplicateKeys(raw);
        assertEquals(Arrays.asList("builtin:this_pc", "builtin:browser", "preset:chrome"), deduped);

        List<String> reordered = ConfigManager.reorderKeyList(deduped, 0, 2);
        assertEquals(Arrays.asList("builtin:browser", "preset:chrome", "builtin:this_pc"), reordered);

        // Out of bounds should safely leave order unchanged
        assertEquals(reordered, ConfigManager.reorderKeyList(reordered, -1, 1));
        assertEquals(reordered, ConfigManager.reorderKeyList(reordered, 0, 99));

        List<String> recent = Arrays.asList("builtin:notes", "builtin:music", "builtin:photos");
        List<String> updated = ConfigManager.prependRecentKey(recent, "builtin:music", 3);
        assertEquals(Arrays.asList("builtin:music", "builtin:notes", "builtin:photos"), updated);

        List<String> capped = ConfigManager.prependRecentKey(updated, "builtin:settings", 3);
        assertEquals(Arrays.asList("builtin:settings", "builtin:music", "builtin:notes"), capped);
    }

    @Test
    public void aiMessageAndSessionRoundTripJsonSafely() throws Exception {
        AiMessage msg = new AiMessage(AiMessage.ROLE_ERROR, "API key required")
                .withAction(AiMessage.ACTION_OPEN_AI_SETTINGS, "AI Settings");
        AiMessage restoredMsg = AiMessage.fromJson(msg.toJson());
        assertEquals(AiMessage.ROLE_ERROR, restoredMsg.role);
        assertEquals("API key required", restoredMsg.text);
        assertEquals(AiMessage.ACTION_OPEN_AI_SETTINGS, restoredMsg.actionType);
        assertEquals("AI Settings", restoredMsg.actionLabel);

        AiSession session = AiSession.createNew("Coding Help");
        session.messages.add(new AiMessage(AiMessage.ROLE_USER, "Explain Java streams"));
        session.messages.add(restoredMsg);

        AiSession restoredSession = AiSession.fromJson(session.toJson());
        assertEquals("Coding Help", restoredSession.title);
        assertEquals(2, restoredSession.messages.size());
        assertEquals("Explain Java streams", restoredSession.messages.get(0).text);
        assertEquals(AiMessage.ACTION_OPEN_AI_SETTINGS, restoredSession.messages.get(1).actionType);
    }

    @Test
    public void aiApiClientParsesProvidersAndResponsesCleanly() {
        assertTrue(AiApiClient.isGeminiEndpoint(AiApiClient.ENDPOINT_GEMINI));
        assertFalse(AiApiClient.isGeminiEndpoint(AiApiClient.ENDPOINT_OPENAI));
        assertTrue(AiApiClient.isLocalHost("localhost"));
        assertTrue(AiApiClient.isLocalHost("192.168.1.20"));
        assertFalse(AiApiClient.isLocalHost("api.openai.com"));

        assertEquals(AiApiClient.ENDPOINT_GROQ, AiApiClient.getDefaultEndpointForProvider(AiApiClient.PROVIDER_GROQ));
        assertEquals("gemini-2.5-flash", AiApiClient.getDefaultModelForProvider(AiApiClient.PROVIDER_GEMINI));

        String openAiJson = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Halo dari OpenAI!\"}}]}";
        assertEquals("Halo dari OpenAI!", AiApiClient.parseOpenAiResponse(openAiJson));

        String geminiJson = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Halo dari Gemini!\"}]}}]}";
        assertEquals("Halo dari Gemini!", AiApiClient.parseGeminiResponse(geminiJson));

        String sysPrompt = AiApiClient.buildSystemPrompt("ArtDroid AI", "id");
        assertTrue(sysPrompt.contains("AlfaDesk Team"));
        assertTrue(sysPrompt.contains("ArtDroid AI"));
    }

    @Test
    public void aiCommandExecutorHandlesSlashAndSystemControlsHonestly() {
        assertEquals("file manager", AiCommandExecutor.extractOpenTarget("buka file manager"));
        assertEquals("whatsapp", AiCommandExecutor.extractOpenTarget("open whatsapp"));

        final boolean[] cleared = {false};
        final boolean[] openedSettings = {false};
        final boolean[] returnedDesktop = {false};
        AiCommandExecutor.CommandHost host = new AiCommandExecutor.CommandHost() {
            @Override public boolean openBuiltinApp(String builtinKey) { return "file_manager".equals(builtinKey); }
            @Override public boolean openExternalPreset(String presetKey) { return false; }
            @Override public boolean openInstalledApp(AppEntry entry) { return true; }
            @Override public boolean openSettingsCategory(SettingsCategory category, boolean focusAiSection) {
                openedSettings[0] = true;
                return true;
            }
            @Override public boolean returnToDesktop() {
                returnedDesktop[0] = true;
                return true;
            }
            @Override public boolean openWallpaperPicker() { return false; }
            @Override public int toggleOrSetDarkMode(int targetMode) { return targetMode == -1 ? 2 : targetMode; }
            @Override public void clearChatMessages() { cleared[0] = true; }
        };

        AiCommandExecutor.CommandOutcome help = AiCommandExecutor.tryExecute(null, null, null, host, "/help");
        assertTrue(help.handled);
        assertTrue(help.responseText.contains("/settings"));
        assertTrue(help.responseText.contains("/device"));

        AiCommandExecutor.CommandOutcome clear = AiCommandExecutor.tryExecute(null, null, null, host, "/clear");
        assertTrue(clear.handled);
        assertTrue(clear.clearTriggered);
        assertTrue(cleared[0]);

        AiCommandExecutor.CommandOutcome settings = AiCommandExecutor.tryExecute(null, null, null, host, "/settings ai");
        assertTrue(settings.handled);
        assertTrue(openedSettings[0]);

        AiCommandExecutor.CommandOutcome desktop = AiCommandExecutor.tryExecute(null, null, null, host, "kembali ke desktop");
        assertTrue(desktop.handled);
        assertTrue(returnedDesktop[0]);

        AiCommandExecutor.CommandOutcome failedGallery = AiCommandExecutor.tryExecute(null, null, null, host, "buka gallery");
        assertTrue(failedGallery.handled);
        assertTrue(failedGallery.responseText.toLowerCase().contains("gagal")
                || failedGallery.responseText.toLowerCase().contains("tidak ditemukan"));

        List<AppEntry> sampleApps = Arrays.asList(
                AppEntry.builtin("ArtDroid AI", "artdroid_ai"),
                new AppEntry("Notes Studio", "com.example.notes", "com.example.notes.Main")
        );
        AppEntry found = AiCommandExecutor.findBestMatchingApp(sampleApps, "notes");
        assertEquals("Notes Studio", found != null ? found.label : "");
    }

    @Test
    public void apkSecurityInspectorValidatesSignaturesIntegrityAndWarnings() throws Exception {
        String digestA = ApkSecurityInspector.computeSha256Hex("cert-a".getBytes(StandardCharsets.UTF_8));
        String digestB = ApkSecurityInspector.computeSha256Hex("cert-b".getBytes(StandardCharsets.UTF_8));
        assertFalse(digestA.isEmpty());
        assertNotEquals(digestA, digestB);
        assertTrue(ApkSecurityInspector.doSignaturesMatch(Collections.singletonList(digestA), Arrays.asList(digestB, digestA)));
        assertFalse(ApkSecurityInspector.doSignaturesMatch(Collections.singletonList(digestA), Collections.singletonList(digestB)));

        List<String> cleanWarnings = ApkSecurityInspector.evaluateSecurityFindings(
                new String[]{"android.permission.INTERNET"},
                false, true, 35, false, true);
        assertTrue(cleanWarnings.isEmpty());

        List<String> riskyWarnings = ApkSecurityInspector.evaluateSecurityFindings(
                new String[]{"android.permission.BIND_DEVICE_ADMIN", "android.permission.SYSTEM_ALERT_WINDOW", "android.permission.REQUEST_INSTALL_PACKAGES"},
                true, false, 23, true, false);
        assertTrue(riskyWarnings.size() >= 5);

        assertEquals("Folder Downloads perangkat",
                ApkSecurityInspector.deriveSourceLabel(new File("/storage/emulated/0/Download/sample.apk"), false));

        File brokenFile = File.createTempFile("broken_test", ".apk");
        File validZipMissingDex = File.createTempFile("nodex_test", ".apk");
        File validZipStruct = File.createTempFile("struct_test", ".apk");
        try {
            try (FileOutputStream fos = new FileOutputStream(brokenFile)) {
                fos.write("not a zip apk".getBytes(StandardCharsets.UTF_8));
            }
            assertFalse(ApkSecurityInspector.isZipIntegrityOk(brokenFile));
            assertFalse(ApkSecurityInspector.hasApkSigningBlockV2(brokenFile));

            try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(validZipMissingDex))) {
                zos.putNextEntry(new ZipEntry("AndroidManifest.xml"));
                zos.write(new byte[]{1, 2, 3, 4});
                zos.closeEntry();
            }
            assertFalse(ApkSecurityInspector.isZipIntegrityOk(validZipMissingDex));

            try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(validZipStruct))) {
                zos.putNextEntry(new ZipEntry("AndroidManifest.xml"));
                zos.write(new byte[]{1, 2, 3, 4});
                zos.closeEntry();
                zos.putNextEntry(new ZipEntry("classes.dex"));
                zos.write(new byte[]{5, 6, 7, 8});
                zos.closeEntry();
            }
            assertTrue(ApkSecurityInspector.isZipIntegrityOk(validZipStruct));
            assertFalse(ApkSecurityInspector.hasApkSigningBlockV2(validZipStruct));
        } finally {
            brokenFile.delete();
            validZipMissingDex.delete();
            validZipStruct.delete();
        }
    }

    @Test
    public void apkInstallerManagerMapsSystemErrorCodesClearly() {
        assertTrue(ApkInstallerManager.mapStatusCodeToUserMessage(PackageInstaller.STATUS_FAILURE_BLOCKED, "", false)
                .contains("Play Protect"));
        assertTrue(ApkInstallerManager.mapStatusCodeToUserMessage(PackageInstaller.STATUS_FAILURE_CONFLICT, "", false)
                .toLowerCase().contains("signature"));
        assertTrue(ApkInstallerManager.mapStatusCodeToUserMessage(PackageInstaller.STATUS_FAILURE_INCOMPATIBLE, "", false)
                .toLowerCase().contains("kompatibel"));
        assertTrue(ApkInstallerManager.mapStatusCodeToUserMessage(PackageInstaller.STATUS_FAILURE_INVALID, "", false)
                .toLowerCase().contains("rusak"));
        assertTrue(ApkInstallerManager.mapStatusCodeToUserMessage(PackageInstaller.STATUS_FAILURE_STORAGE, "", false)
                .toLowerCase().contains("penyimpanan"));
        assertTrue(ApkInstallerManager.mapStatusCodeToUserMessage(PackageInstaller.STATUS_SUCCESS, "", true)
                .toLowerCase().contains("success"));
    }
}
