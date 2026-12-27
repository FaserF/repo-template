"""Canonical MCPHub ``$smart`` metadata, enrichments, and synonyms for ``smarthome-launcher``.

Zero private hostnames, domains, or IPs. Shared across ``repo-template``, MCPHub optimizers,
and MCPHub plugin catalogs so all ADB / Android / TV / Phone / Virtual Android queries route
cleanly to ``smarthome-launcher``.
"""

from __future__ import annotations

SMARTHOME_LAUNCHER_SERVER_NAME = "smarthome-launcher"

SMARTHOME_LAUNCHER_SERVER_META: tuple[str, list[str]] = (
    (
        "SmartHome Launcher (HA): ADB, Android TV, Phone & Virtual Android Steuerung — "
        "Shell, Screenshot, UI-Dump, Tap/Swipe, Logcat, APK-Install, Akku, SMS, "
        "Benachrichtigungen, Anrufe, Medien & Szenen.",
        [
            "adb",
            "android",
            "launcher",
            "tv",
            "phone",
            "virtual-android",
            "screenshot",
            "ui-dump",
            "apk",
            "shell",
            "logcat",
            "sms",
            "battery",
            "handy",
        ],
    )
)

SMARTHOME_LAUNCHER_TOOL_ENRICHMENTS: dict[str, tuple[str, str]] = {
    "smarthome-launcher:smarthome-launcher-launcher_list_devices": (
        "[PRIMARY READ] Alle Android/ADB/TV/Phone/Virtual-Android Launcher-Geräte auflisten.",
        "adb devices verbundene android geraete auflisten list devices virtual android testbed handy tv launcher",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_adb_command": (
        "[PRIMARY ACTION] ADB-Shell-Befehl exklusiv über Launcher (lokales Self-ADB/Shizuku) ausführen.",
        "adb shell command befehl ausfuehren virtual android testbed tv handy android debug bridge getprop dumpsys pm am",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_screenshot": (
        "[PRIMARY READ/ACTION] Screenshot (PNG) von Virtual Android, TV oder Handy via Launcher aufnehmen.",
        "adb screenshot screencap bildschirmfoto aufnehmen virtual android tv handy android screen capture",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_ui_tree": (
        "[PRIMARY READ] UI-Baum / Accessibility-Hierarchie (uiautomator dump) datenschutzbereinigt auslesen.",
        "adb ui dump uiautomator xml accessibility tree element hierarchy android bildschirm auslesen virtual android",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_ui_action": (
        "[PRIMARY ACTION] Tippen, Wischen, Scrollen, Texteingabe oder Node-Aktion via Launcher (Accessibility/Self-ADB).",
        "adb input tap swipe scroll click long click set text ui action koordinaten android steuerung virtual android",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_logcat": (
        "[PRIMARY READ/ACTION] Begrenzte Android ADB logcat Zeilen (mit Secret-Redaction) abrufen.",
        "adb logcat logs fehler debug android crash dumpsys virtual android tv handy",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_install_apk": (
        "[PRIMARY ACTION] APK per URL/Pfad via Launcher installieren (ersetzt adb install).",
        "adb install apk app installieren sideload update virtual android tv handy android",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_list_apps": (
        "[PRIMARY READ] Installierte Android-Apps/Pakete auf dem Gerät auflisten (pm list packages).",
        "adb pm list packages installierte apps pakete android tv handy virtual android",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_launch_app": (
        "[PRIMARY ACTION] Android-App per Paketname starten (ersetzt adb monkey/am start).",
        "adb app starten launch open package am start android tv handy virtual android",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_stop_app": (
        "[PRIMARY ACTION] Laufende Android-App stoppen (am force-stop).",
        "adb app stoppen beenden force stop kill package android tv handy virtual android",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_uninstall_app": (
        "[ACTION] Android-App deinstallieren oder deaktivieren (adb uninstall).",
        "adb uninstall app entfernen deinstallieren disable package android tv handy",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_send_remote_key": (
        "[PRIMARY ACTION] Fernbedienungs-Taste / ADB Keyevent senden (HOME, BACK, DPAD, PLAY_PAUSE, VOLUME).",
        "adb keyevent input keyevent fernbedienung remote key dpad home back enter play pause volume tv android",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_files_transfer": (
        "[ACTION] Dateien auf Android-Gerät auflisten, hochladen, herunterladen oder löschen (adb push/pull).",
        "adb push pull ls files dateien uebertragen download upload android tv handy virtual android",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_debloat": (
        "[ACTION] TV/Android Debloat-Katalog anzeigen, anwenden oder rückgängig machen.",
        "adb debloat bloatware entfernen disable system apps android tv",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_set_tweak": (
        "[ACTION] Launcher/Android Companion Tweak setzen (private_dns, animation_scale, clear_caches).",
        "adb settings put private dns animation scale cache leeren tweak android tv",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_device_vitals": (
        "[PRIMARY READ] Akku, Ladestand, Netzwerk, CPU/RAM, Vordergrund-App und lokales ADB bereit prüfen.",
        "handy akku batteriestand ladestand status vitals cpu ram wifi netzwerk android phone mobile get status",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_phone_notifications": (
        "[READ/ACTION] Android Benachrichtigungen lesen, verwerfen oder beantworten.",
        "handy benachrichtigungen notifications lesen antworten dismiss reply android phone",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_phone_sms": (
        "[READ/ACTION — SEND GATED] SMS auf Android Handy auflisten oder senden (Senden gated!).",
        "handy sms nachrichten lesen senden text message android phone",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_phone_calls": (
        "[READ/ACTION — CALL GATED] Anrufliste lesen oder Anruf starten (Starten gated!).",
        "handy anruf anrufliste call log telefonieren place call android phone",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_phone_control": (
        "[ACTION — GATED] Handy klingeln, DND, Klingelton, Lautstärke, Taschenlampe oder Zwischenablage.",
        "handy klingeln ring dnd stumm lautstaerke taschenlampe torch clipboard zwischenablage android phone",
    ),
    "smarthome-launcher:smarthome-launcher-launcher_media_control": (
        "[ACTION] Mediensteuerung (play, pause, stop, next, previous, volume, mute) am Launcher.",
        "tv android media play pause volume lautstaerke mute steuern launcher",
    ),
}

LAUNCHER_MCP_SYNONYMS: dict[str, list[str]] = {
    "adb": [SMARTHOME_LAUNCHER_SERVER_NAME],
    "adb_shell": [SMARTHOME_LAUNCHER_SERVER_NAME],
    "android": [SMARTHOME_LAUNCHER_SERVER_NAME],
    "akku": [SMARTHOME_LAUNCHER_SERVER_NAME, "battery", "vitals"],
    "apk": [SMARTHOME_LAUNCHER_SERVER_NAME, "install"],
    "handy": [SMARTHOME_LAUNCHER_SERVER_NAME],
    "logcat": [SMARTHOME_LAUNCHER_SERVER_NAME],
    "mobile": [SMARTHOME_LAUNCHER_SERVER_NAME],
    "phone": [SMARTHOME_LAUNCHER_SERVER_NAME],
    "screenshot": [SMARTHOME_LAUNCHER_SERVER_NAME],
    "sms": [SMARTHOME_LAUNCHER_SERVER_NAME],
    "tv": [SMARTHOME_LAUNCHER_SERVER_NAME],
    "uiautomator": [SMARTHOME_LAUNCHER_SERVER_NAME],
    "virtual-android": [SMARTHOME_LAUNCHER_SERVER_NAME],
}
