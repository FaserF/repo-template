"""Canonical MCPHub ``$smart`` metadata, enrichments, and synonyms for unified ``cevlon``.

Zero private hostnames, domains, or IPs. Replaces all legacy servers (``android-adb``,
``mobile-link``, ``smarthome-launcher``, ``jarvis``, ``hermes-agent-hub``) so every ADB,
Android, TV, Phone, Virtual Android, QA/E2E, Jarvis, and Hermes-Hub query routes cleanly
to ``cevlon``.
"""

from __future__ import annotations

SMARTHOME_LAUNCHER_SERVER_NAME = "cevlon"

SMARTHOME_LAUNCHER_SERVER_META: tuple[str, list[str]] = (
    (
        "Cevlon Unified Control Plane: ADB, Android TV, Phone & Virtual Android (Shell, "
        "Screenshot, UI-Dump, Tap/Swipe, Logcat, APK, QA/E2E, Akku, SMS, Anrufe) + Hub "
        "(RAG, Memory, Telegram, Cron, Kanban, Skills, Delegate, A2A, Status, Logs, Host FS).",
        [
            "cevlon",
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
            "qa",
            "e2e",
            "sms",
            "battery",
            "handy",
            "jarvis",
            "hermes",
            "rag",
            "memory",
            "telegram",
            "kanban",
            "cron",
        ],
    )
)

SMARTHOME_LAUNCHER_TOOL_ENRICHMENTS: dict[str, tuple[str, str]] = {
    "cevlon:cevlon-cevlon_list_devices": (
        "[PRIMARY READ] Alle Cevlon Android/ADB/TV/Phone/Virtual-Android/Windows Geräte auflisten.",
        "adb devices verbundene android geraete auflisten list devices virtual android testbed handy tv launcher cevlon",
    ),
    "cevlon:cevlon-cevlon_adb_command": (
        "[PRIMARY ACTION] ADB-Shell-Befehl exklusiv über Cevlon (lokales Self-ADB/Shizuku).",
        "adb shell command befehl ausfuehren virtual android testbed tv handy android debug bridge getprop dumpsys pm am cevlon",
    ),
    "cevlon:cevlon-cevlon_screenshot": (
        "[PRIMARY READ/ACTION] Screenshot (PNG) von Virtual Android, TV oder Handy via Cevlon.",
        "adb screenshot screencap bildschirmfoto aufnehmen virtual android tv handy android screen capture cevlon",
    ),
    "cevlon:cevlon-cevlon_ui_tree": (
        "[PRIMARY READ] UI-Baum / Accessibility-Hierarchie (uiautomator dump) mit Secret-Redaction.",
        "adb ui dump uiautomator xml accessibility tree element hierarchy android bildschirm auslesen virtual android cevlon",
    ),
    "cevlon:cevlon-cevlon_ui_action": (
        "[PRIMARY ACTION] Tippen, Wischen, Scrollen, Texteingabe oder Node-Aktion via Cevlon.",
        "adb input tap swipe scroll click long click set text ui action koordinaten android steuerung virtual android cevlon",
    ),
    "cevlon:cevlon-cevlon_logcat": (
        "[PRIMARY READ/ACTION] Begrenzte Android ADB logcat Zeilen (mit Secret-Redaction) abrufen.",
        "adb logcat logs fehler debug android crash dumpsys virtual android tv handy cevlon",
    ),
    "cevlon:cevlon-cevlon_install_apk": (
        "[PRIMARY ACTION] APK per URL/Pfad via Cevlon installieren (ersetzt adb install).",
        "adb install apk app installieren sideload update virtual android tv handy android cevlon",
    ),
    "cevlon:cevlon-cevlon_list_apps": (
        "[PRIMARY READ] Installierte Android-Apps/Pakete auflisten (pm list packages).",
        "adb pm list packages installierte apps pakete android tv handy virtual android cevlon",
    ),
    "cevlon:cevlon-cevlon_launch_app": (
        "[PRIMARY ACTION] Android-App per Paketname starten (ersetzt adb monkey/am start).",
        "adb app starten launch open package am start android tv handy virtual android cevlon",
    ),
    "cevlon:cevlon-cevlon_stop_app": (
        "[PRIMARY ACTION] Laufende Android-App stoppen (am force-stop).",
        "adb app stoppen beenden force stop kill package android tv handy virtual android cevlon",
    ),
    "cevlon:cevlon-cevlon_uninstall_app": (
        "[ACTION] Android-App deinstallieren oder deaktivieren (adb uninstall).",
        "adb uninstall app entfernen deinstallieren disable package android tv handy cevlon",
    ),
    "cevlon:cevlon-cevlon_send_remote_key": (
        "[PRIMARY ACTION] Fernbedienungs-Taste / ADB Keyevent senden (HOME, BACK, DPAD, VOLUME).",
        "adb keyevent input keyevent fernbedienung remote key dpad home back enter play pause volume tv android cevlon",
    ),
    "cevlon:cevlon-cevlon_files_transfer": (
        "[ACTION] Dateien auf Android-Gerät auflisten, hochladen, herunterladen oder löschen.",
        "adb push pull ls files dateien uebertragen download upload android tv handy virtual android cevlon",
    ),
    "cevlon:cevlon-cevlon_debloat": (
        "[ACTION] TV/Android Debloat-Katalog anzeigen, anwenden oder rückgängig machen.",
        "adb debloat bloatware entfernen disable system apps android tv cevlon",
    ),
    "cevlon:cevlon-cevlon_set_tweak": (
        "[ACTION] Cevlon Companion Tweak setzen (private_dns, animation_scale, clear_caches).",
        "adb settings put private dns animation scale cache leeren tweak android tv cevlon",
    ),
    "cevlon:cevlon-cevlon_device_vitals": (
        "[PRIMARY READ] Akku, Ladestand, Netzwerk, CPU/RAM, Vordergrund-App und lokales ADB bereit.",
        "handy akku batteriestand ladestand status vitals cpu ram wifi netzwerk android phone mobile get status cevlon",
    ),
    "cevlon:cevlon-cevlon_phone_notifications": (
        "[READ/ACTION] Android Benachrichtigungen lesen, verwerfen oder beantworten.",
        "handy benachrichtigungen notifications lesen antworten dismiss reply android phone cevlon",
    ),
    "cevlon:cevlon-cevlon_phone_sms": (
        "[READ/ACTION — SEND GATED] SMS auflisten oder senden (Senden gated!).",
        "handy sms nachrichten lesen senden text message android phone cevlon",
    ),
    "cevlon:cevlon-cevlon_phone_calls": (
        "[READ/ACTION — CALL GATED] Anrufliste lesen oder Anruf starten (Starten gated!).",
        "handy anruf anrufliste call log telefonieren place call android phone cevlon",
    ),
    "cevlon:cevlon-cevlon_phone_control": (
        "[ACTION — GATED] Handy klingeln, DND, Klingelton, Lautstärke, Taschenlampe, Zwischenablage.",
        "handy klingeln ring dnd stumm lautstaerke taschenlampe torch clipboard zwischenablage android phone cevlon",
    ),
    "cevlon:cevlon-cevlon_wait_for_node": (
        "[QA/E2E] UI-Baum pollen bis Text/Desc/Res-ID erscheint (autonome CI/Virtual-Android Tests).",
        "qa e2e wait for node selector text ci test virtual android cevlon",
    ),
    "cevlon:cevlon-cevlon_crash_check": (
        "[QA/E2E] Android Crashes/ANRs/Dropbox und Error-Logcat prüfen (optional logcat -c).",
        "qa e2e crash anr dropbox fatal exception logcat check ci test virtual android cevlon",
    ),
    "cevlon:cevlon-cevlon_launch_intent": (
        "[QA/E2E] Component, Action oder Deep-Link URI per am start -W starten (+ TotalTime ms).",
        "qa e2e am start deep link intent launch startup time ms virtual android cevlon",
    ),
    "cevlon:cevlon-cevlon_app_reset": (
        "[QA/E2E] App-Daten zurücksetzen (pm clear, geschützte System-/Launcher-Pakete blockiert).",
        "qa e2e pm clear app reset data state test virtual android cevlon",
    ),
    "cevlon:cevlon-cevlon_app_permissions": (
        "[QA/E2E] Laufzeitberechtigungen oder appops setzen/entziehen (grant/revoke).",
        "qa e2e pm grant revoke permission appops virtual android cevlon",
    ),
    "cevlon:cevlon-cevlon_screen_record": (
        "[QA/E2E] Kurzes MP4 Screenrecording oder PNG Frame-Burst aufnehmen.",
        "qa e2e screenrecord video mp4 burst frames virtual android tv cevlon",
    ),
    "cevlon:cevlon-cevlon_perf_profile": (
        "[QA/E2E] meminfo PSS MB, gfxinfo janky frames % und Vitals profilen.",
        "qa e2e performance profile meminfo pss gfxinfo jank fps cpu ram virtual android cevlon",
    ),
    # Migrated Jarvis / Hermes Hub tools
    "cevlon:cevlon-cevlon_bootstrap": (
        "[HUB READ] Cevlon/Hermes Kontext-Bootstrap (SOUL, USER, MEMORY, Timer, Spezialisten).",
        "hermes jarvis bootstrap context soul user memory status cevlon",
    ),
    "cevlon:cevlon-cevlon_rag_search": (
        "[HUB PRIMARY READ] Hybride Vektor- + Keyword-RAG-Suche (ersetzt jarvis/hermes_rag_search).",
        "jarvis hermes rag search vector memory pgvector wissen suche loesungen cevlon",
    ),
    "cevlon:cevlon-cevlon_memory_read": (
        "[HUB READ] Persistentes Agenten-Gedächtnis lesen (ersetzt hermes_memory_read).",
        "hermes jarvis memory read gedaechtnis erinnerungen lesen cevlon",
    ),
    "cevlon:cevlon-cevlon_remember": (
        "[HUB WRITE] Dauerhaftes Wissen/Lesson in Vektor-Memory speichern.",
        "hermes jarvis remember memory save speichern merken cevlon",
    ),
    "cevlon:cevlon-cevlon_telegram_send": (
        "[HUB ACTION] Telegram-Nachricht über Cevlon Hub senden.",
        "hermes jarvis telegram send nachricht senden bot cevlon",
    ),
    "cevlon:cevlon-cevlon_cron_manage": (
        "[HUB ACTION] Geplante Cron-Jobs auflisten, erstellen oder löschen.",
        "hermes jarvis cron job schedule automation verwalten cevlon",
    ),
    "cevlon:cevlon-cevlon_kanban_manage": (
        "[HUB ACTION] Kanban-Aufgaben in Cevlon Hub verwalten.",
        "hermes jarvis kanban task aufgaben board verwalten cevlon",
    ),
    "cevlon:cevlon-cevlon_delegate_specialist": (
        "[HUB ACTION] Aufgabe an Hermes Spezialisten delegieren (infra-ops, smarthome-media, code-architect).",
        "hermes delegate specialist agent aufgabe delegieren cevlon",
    ),
    "cevlon:cevlon-cevlon_hub_status": (
        "[HUB PRIMARY READ] Cevlon Hub Status, Health und Dienste (ersetzt jarvis_get_status).",
        "jarvis hermes hub status health diagnostics uptime cevlon",
    ),
    "cevlon:cevlon-cevlon_hub_logs": (
        "[HUB READ] Aktuelle Cevlon Hub Logs abrufen (ersetzt jarvis_get_logs).",
        "jarvis hermes hub logs fehler debug cevlon",
    ),
    "cevlon:cevlon-cevlon_host_fs": (
        "[HUB READ] Read-only Host-Dateisystem Inspektion (list, read, search).",
        "jarvis host fs read file list dir search datei lesen cevlon",
    ),
}

LAUNCHER_MCP_SYNONYMS: dict[str, list[str]] = {
    k: [SMARTHOME_LAUNCHER_SERVER_NAME]
    for k in (
        "adb",
        "adb_shell",
        "android",
        "akku",
        "apk",
        "cron",
        "e2e",
        "handy",
        "hermes",
        "jarvis",
        "kanban",
        "logcat",
        "memory",
        "mobile",
        "phone",
        "qa",
        "rag",
        "screenshot",
        "sms",
        "telegram",
        "tv",
        "uiautomator",
        "virtual-android",
    )
}
