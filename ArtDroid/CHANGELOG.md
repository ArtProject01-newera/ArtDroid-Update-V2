# Changelog — ArtDroid PC Launcher

## v1.0.1 (Windows 11 Settings UI Redesign)
- Complete Windows 11 Fluent Settings redesign (`SettingsActivity`) with dual-pane left sidebar + right content layout on tablets/desktops and responsive navigation drawer on phones.
- Added 17 functional Settings sections: Home, User Profile, Appearance & Personalization (with live theme preview), Desktop, Taskbar, Start Menu, Display, Applications, Window Management, Browser, File Manager, Notifications, Privacy & Security, Performance, Storage & Backup, Language, and About ArtDroid.
- Added live Settings search across all categories and controls, dynamic Accent Color palette, and full English / Bahasa Indonesia localization.
- Connected all new desktop, taskbar, start menu, window manager, browser, file manager, and notification preferences to `ConfigManager` and JSON backup/restore.

## v1.0.0 (HyperDroid Feature Expansion)
- Native Android Java PC Launcher (`com.alfadesk.artdroid`, API 21–35).
- Windows 11 Desktop, Drag-and-Drop Grid, Folders, Sticky Note Widget, Quick Tools Widget, System Monitor Widget, and Virtual Workspaces (create, rename, remove).
- Floating Window Manager (Move, Resize, Minimize, Maximize, Snap Left/Right, Touch Window Switcher & Alt+Tab).
- Floating Web Apps (`FloatingWebAppView`) and built-in Web App Manager (`WebAppManagerView`).
- Display Profiles (Auto, Phone Compact, Phone Standard, Tablet HD, Desktop PC) and custom scale slider (`75%–140%`).
- Multi-language support for English and Bahasa Indonesia (`LocaleHelper`).
- Built-in File Manager (with Storage Access Framework), Multi-Tab Browser, Calculator, Notes, Calendar, Clock, Photos, Music Player, Video Player, PDF Viewer, Text Editor, System Information, and Settings.
- App personalization (rename shortcut, custom icon, reset to default) and Default Launcher status integration.
- Full JSON Backup Export/Import via Storage Access Framework (`BackupHelper`) and Theme Accent Colors.
- Bluetooth mouse hover/right-click/scroll-wheel and keyboard shortcut support.
- Automated GitHub Actions APK build (`testDebugUnitTest`, `assembleDebug`, optional signed release).
