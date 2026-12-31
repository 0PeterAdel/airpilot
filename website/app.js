/* SPDX-License-Identifier: Apache-2.0
   Copyright 2026 Peter Adel / AirPilot Contributors
   https://github.com/0PeterAdel/airpilot */

/* ==========================================================================
   AirPilot Launch Website — Interactive Engine
   Zero dependencies, volumetric orb, real Android 15 phone simulator,
   interruptible beat choreography, EN/AR RTL, reduced-motion poster frames.
   ========================================================================== */

(() => {
  "use strict";

  const HASH_V150 = "d27fe67b84cef37ddd347cc88f4dba83c7769929c49fcd3f52f2ddab347313dc";
  const ADB_COMMANDS = {
    unix: `curl -fL "https://github.com/0PeterAdel/airpilot/releases/download/v1.5.0/AirPilot.apk" -o ~/Downloads/AirPilot.apk && echo "${HASH_V150}  $HOME/Downloads/AirPilot.apk" | sha256sum -c - && adb install -r ~/Downloads/AirPilot.apk`,
    win: `curl.exe -fL "https://github.com/0PeterAdel/airpilot/releases/download/v1.5.0/AirPilot.apk" -o "$env:USERPROFILE\\Downloads\\AirPilot.apk"; if ($?) { adb install -r "$env:USERPROFILE\\Downloads\\AirPilot.apk" }`,
  };

  const I18N = {
    en: {
      page_title: "AirPilot — Free Open-Source Android Voice & Vision AI Agent",
      skip_link: "Skip to content",
      nav_demo: "Demo",
      nav_screens: "Screens",
      nav_compare: "Compare",
      nav_install: "Install",
      nav_faq: "FAQ",
      nav_download: "Download",
      lang_btn: "العربية",
      lang_btn_aria: "Switch language to Arabic",
      hero_title: "Speak to your phone.<br>Keep your keys.",
      hero_lead:
        "An open-source Android voice and vision agent that runs on your own free Gemini Live, OpenRouter, Groq, or local Ollama keys. No proxy server. 12.5 MB total (incl. offline ONNX Wake Word).",
      hero_cta_download: "Download APK · 12.5 MB",
      hero_cta_adb: "Install via ADB",
      store_get_on: "Get it on",
      spec_size: "12.5 MB APK",
      spec_live: "Free Gemini Live",
      spec_vt: "0/59 VirusTotal (v1.5.0)",
      spec_android: "Android 11–16",
      orb_caption: "Live voice & screen orb",
      orb_pause: "Pause",
      orb_play: "Play",
      sat_hud_label: "Listening…",
      sat_mem_title: "SQLite · On-device",
      sat_mem_sub: "0 cloud sync",
      demo_title: "Four states.<br>One clear HUD.",
      demo_sub:
        "Click any chapter below to jump to that moment in this real Android 15 recording of AirPilot v1.5.0.",
      demo_badge: "Real recording · Xiaomi Android 15 (HyperOS) · AirPilot v1.5.0",
      demo_pause: "Pause",
      demo_play: "Play",
      demo_replay_aria: "Replay video",
      demo_mute_aria: "Mute video",
      demo_unmute_aria: "Unmute video",
      state_listening_title: "0:00 · Wake Word & Voice Match",
      state_listening_desc:
        "Enrolls a custom wake phrase locally with Silero VAD v5 and 96-D voiceprint lock, then opens on the home screen.",
      state_acting_title: "0:21 · YouTube & Auto-Update",
      state_acting_desc:
        "Opens YouTube hands-free, skips the ad, plays music, and previews the SHA-256-verified v1.5.0 update and Bento menu.",
      state_memory_title: "1:31 · X Control & Timer",
      state_memory_desc:
        "Scrolls X with the live Cyan Glider cursor, types a reply, and launches a 2-minute Clock timer directly.",
      state_shield_title: "2:11 · Gmail & Screen AirPilot",
      state_shield_desc:
        "Composes a bilingual email in Gmail, translates it via the floating Screen AirPilot overlay, and stops cleanly.",
      hud_listening: "Listening…",
      hud_acting: "Acting…",
      hud_memory: "Memory recalled",
      hud_shield: "Paused for approval",
      hud_stopped: "Stopped instantly",
      os_date: "Sun, Dec 20 · Cairo 24°",
      os_search_hint: "Search apps or web",
      app_whatsapp: "WhatsApp",
      app_youtube: "YouTube",
      app_mail: "Mail",
      app_maps: "Maps",
      app_settings: "Settings",
      app_camera: "Camera",
      app_calendar: "Calendar",
      launch_done: "Opened in 180 ms — zero swiping",
      wa_title: "Chats",
      wa_chip_all: "All",
      wa_chip_unread: "Unread",
      wa_chip_groups: "Groups",
      chat_ahmad: "Ahmad Hassan",
      chat_ahmad_msg: "Sending the APK notes now",
      chat_team: "Product Team",
      chat_team_msg: "Android 15 build passed CI",
      chat_sara: "Sara Adel",
      chat_sara_msg: "Voice speed feels instant",
      chat_mina: "Mina Nabil",
      chat_mina_msg: "Check the PR screenshot",
      chat_ops: "Cloud Ops",
      chat_ops_msg: "Release v1.5.0 verified",
      wa_nav_chats: "Chats",
      wa_nav_updates: "Updates",
      wa_nav_calls: "Calls",
      wa_online: "online",
      wa_msg_in_1: "Did you test the new APK on Android 11?",
      wa_msg_in_2: "Let me know if Arabic shortcuts work.",
      wa_msg_out_1: "Just verified — opens WhatsApp directly in under 200 ms.",
      wa_composer_hint: "Message",
      yt_title: "Watch",
      yt_chip_all: "All",
      yt_chip_android: "Android",
      yt_chip_agents: "Agents",
      yt_chip_ar: "Arabic",
      yt_vid_1: "Voice-first Android workflows on OLED",
      yt_vid_1_sub: "Open Mobile · 12K views",
      yt_vid_2: "Local SQLite memory for mobile agents",
      yt_vid_2_sub: "Dev Guild · 8.4K views",
      yt_nav_home: "Home",
      yt_nav_shorts: "Shorts",
      yt_nav_lib: "Library",
      ans_card_label: "Memory recalled",
      ans_card_body: "“Done — tapped Search directly without scrolling and kept replies in Egyptian Arabic.”",
      bank_title: "Instant Transfer",
      bank_acct: "Main Checking · •••• 4821",
      bank_redacted: "Redacted",
      bank_to_label: "Recipient",
      bank_to_name: "Omar Khaled",
      bank_amt_label: "Amount",
      bank_note: "Monthly rent",
      bank_otp_blocked: "OTP blocked",
      bank_send_btn: "Send transfer",
      step_listening_1: "Listening to voice",
      step_listening_2: "Launching WhatsApp",
      step_listening_3: "Opened in 180 ms",
      step_acting_1: "Tapping Search (#4)",
      step_acting_2: "Filtering “Ahmad”",
      step_acting_3: "Chat opened live",
      step_memory_1: "Reading SQLite memory",
      step_memory_2: "Skipping scroll → Search",
      step_memory_3: "Answer card ready",
      step_shield_1: "Approaching transfer",
      step_shield_2: "Safety Gate paused",
      step_shield_3: "Waiting for you",
      sim_voice_label: "Live voice request",
      sim_voice_quote: "“Open WhatsApp and search Ahmad”",
      sim_mem_quote: "Pinned: “Prefer Egyptian Arabic replies”",
      sim_mem_badge: "Local only · prompt-injection fenced",
      sim_mem_playbook: "Playbook: Tap Search directly",
      sim_shield_label: "OnDeviceSafetyGate intercepted",
      sim_shield_quote: "Confirm “Send transfer” before AirPilot taps?",
      sim_shield_badge: "Passwords, OTPs & banks blocked",
      sim_cancel: "Cancel",
      sim_confirm: "Allow once",
      sim_cancelled_msg: "Blocked — action cancelled safely.",
      sim_confirmed_msg: "Demo only: user approved this single tap.",
      stop_demo_msg: "Session stopped immediately by user tap.",
      screens_title: "Captured on<br>Android 15.",
      screens_sub:
        "Real OLED screens with full edge-to-edge insets, searchable dark bottom sheets, and zero jarring white popups.",
      shot_welcome_t: "Pure OLED onboarding",
      shot_welcome_d: "True black canvas with the animated AirPilot Orb and zero clutter.",
      shot_providers_t: "Multi-provider picker sheet",
      shot_providers_d:
        "Full-width dark bottom sheet covering Gemini, OpenRouter, Groq, Ollama, and custom APIs.",
      shot_openrouter_t: "One-tap OpenRouter OAuth PKCE",
      shot_openrouter_d:
        "Sign in straight from the phone with zero backend server and zero client secret.",
      shot_models_t: "Live model discovery",
      shot_models_d:
        "Fetches active models the moment you connect a key and auto-picks the fastest Live Voice model.",
      shot_access_t: "Guided Accessibility setup",
      shot_access_d:
        "Shows your real installed apps orbiting the glider with device-aware Restricted Settings help.",
      alt_welcome: "AirPilot welcome screen on Android 15 showing the glowing orb and Get started button",
      alt_providers: "AirPilot full-width dark bottom sheet listing Gemini, OpenRouter, Groq, Ollama, and custom APIs",
      alt_openrouter: "AirPilot OpenRouter OAuth PKCE one-tap sign-in screen on Android 15",
      alt_models: "AirPilot searchable live Gemini voice model picker sheet with LIVE badges",
      alt_access: "AirPilot Accessibility permission screen showing installed apps orbiting the cyan glider",
      compare_title: "Why AirPilot?",
      compare_sub:
        "Built to be tiny, free-tier friendly, private by default, and fluent in both Arabic and English.",
      cmp_col_feature: "Capability",
      cmp_col_paid: "Paid proxy agents",
      cmp_col_heavy: "Heavy multi-APK agents",
      cmp_size: "Universal APK size",
      cmp_size_paid: "Cloud app + subscription",
      cmp_size_heavy: "~63 MB split across 3 APKs",
      cmp_voice: "Live voice + screen",
      cmp_voice_ap: "Free Gemini Live key",
      cmp_voice_paid: "Paid monthly plan",
      cmp_voice_heavy: "Paid OpenAI key required",
      cmp_android: "Android compatibility",
      cmp_android_ap: "Android 11–16 (API 30+)",
      cmp_android_paid: "Varies by service",
      cmp_android_heavy: "Android 12+ (shots 14+)",
      cmp_memory: "On-device memory",
      cmp_memory_ap: "SQLite + App Playbooks",
      cmp_memory_paid: "Stored on vendor cloud",
      cmp_memory_heavy: "Stateless per request",
      cmp_arabic: "Arabic RTL & shortcuts",
      cmp_arabic_ap: "Native RTL + Arabic open_app",
      cmp_arabic_paid: "Limited",
      cmp_arabic_heavy: "English & Chinese only",
      cmp_privacy: "License & transparency",
      cmp_privacy_ap: "Apache 2.0 · CI-signed · 0/59 VT",
      cmp_privacy_paid: "Closed source",
      cmp_privacy_heavy: "MIT open source",
      install_title: "Install and verify v1.5.0.",
      install_sub:
        "One signed universal APK for Android 11 through 16. Verify its SHA-256 checksum or install directly via ADB.",
      inst_apk_title: "Install directly on Android",
      inst_apk_desc: "Download the signed release APK (12.54 MB, incl. offline ONNX Wake Word) from GitHub Releases, Uptodown, or Obtainium.",
      inst_apk_btn: "Download AirPilot v1.5.0",
      copy_sha: "Copy SHA-256",
      copy_cmd: "Copy command",
      copied: "Copied",
      inst_step_1:
        "If Google Play Protect pauses a browser download, open <strong>Play Store → Profile → Play Protect → Settings</strong> and turn off scanning temporarily.",
      inst_step_2: "Install <strong>AirPilot.apk</strong>, then turn Play Protect right back on.",
      inst_step_3:
        "On Android 13–16: open <strong>App info → ⋮ → Allow restricted settings</strong>, then enable <strong>AirPilot Controls</strong> in Accessibility.",
      inst_release_link: "Release notes & SHA256SUMS",
      inst_vt_link: "VirusTotal 0/59 (v1.5.0)",
      inst_obtainium_link: "Install via Obtainium",
      inst_adb_title: "One-line ADB install",
      inst_adb_desc: "Bypasses the browser Play Protect prompt. Connect your phone with USB debugging enabled and run the command for your computer.",
      inst_providers_link: "Free provider setup guide",
      faq_title: "Good to know.",
      faq_sub: "Answers on free API keys, Play Protect, security, and device compatibility.",
      faq_ask_link: "Ask on GitHub Discussions",
      closing_title: "Your phone, on voice.",
      closing_meta: "Android 11–16 · v1.5.0",
      closing_notes: "Release notes",
      faq_1_q: "Is AirPilot really free to run?",
      faq_1_a:
        "Yes. AirPilot is Apache 2.0 open source with no subscription or proxy server. Paste a free Google AI Studio key for Gemini Live voice + screen, sign in with OpenRouter for <code>:free</code> models, use Groq, or point it at a local Ollama server.",
      faq_2_q: "Why does Play Protect warn about sideloaded APKs?",
      faq_2_a:
        "Google Play Protect Enhanced Fraud Protection inspects any browser-downloaded APK that requests <code>BIND_ACCESSIBILITY_SERVICE</code>. You can verify the release checksum above, review the full source code, or install cleanly via ADB. A Play Protect appeal has also been submitted for AirPilot.",
      faq_3_q: "How are passwords, OTPs, and banking apps protected?",
      faq_3_a:
        "API keys are encrypted inside <code>AndroidKeyStore</code> (AES-256-GCM) with cloud backups disabled. Password inputs, permission dialogs, installers, and banking apps are blocked from automation, and risky taps (Send, Delete, Pay) ask for explicit on-screen confirmation.",
      faq_4_q: "Which Android versions are supported?",
      faq_4_a:
        "One universal APK supports Android 11 through Android 16 (API 30–36). On Android 13+, AirPilot uses the native Accessibility InputMethod bridge; on Android 11–12, it automatically falls back to <code>ACTION_SET_TEXT</code> and <code>ACTION_IME_ENTER</code>.",
      faq_5_q: "Why does Accessibility disconnect on Xiaomi / HyperOS?",
      faq_5_a:
        "Aggressive OEM task killers can drop Accessibility binders when clearing Recents. AirPilot v1.5.0 includes built-in <strong>Always-Ready Standby + Recents Shield</strong> (skips Clear All X automatically) plus optional 0.1s <strong><code>WRITE_SECURE_SETTINGS</code> / Shizuku</strong> auto-heal. Also keep Battery on <strong>No restrictions</strong> and enable <strong>Autostart</strong>.",
      faq_6_q: "Can I contribute a provider or translation?",
      faq_6_a:
        "Yes! Check our open <a href=\"https://github.com/0PeterAdel/airpilot/issues?q=is%3Aissue+is%3Aopen+label%3A%22good+first+issue%22\" target=\"_blank\" rel=\"noopener noreferrer\">good first issues</a> and <a href=\"https://github.com/0PeterAdel/airpilot/blob/main/CONTRIBUTING.md\" target=\"_blank\" rel=\"noopener noreferrer\">CONTRIBUTING.md</a>. Every PR automatically runs unit tests, Android Lint, and builds a downloadable debug APK.",
      foot_releases: "Releases",
      foot_discussions: "Discussions",
      foot_security: "Security",
      foot_disclaimer:
        "AirPilot is an independent open-source project and is not affiliated with Google, OpenAI, OpenRouter, or Groq.",
    },
    ar: {
      page_title: "AirPilot — مساعد صوتي وبصري مجاني ومفتوح المصدر لأندرويد",
      skip_link: "انتقل إلى المحتوى",
      nav_demo: "التجربة",
      nav_screens: "اللقطات",
      nav_compare: "المقارنة",
      nav_install: "التثبيت",
      nav_faq: "الأسئلة",
      nav_download: "تحميل",
      lang_btn: "English",
      lang_btn_aria: "Switch language to English",
      hero_title: "تحدّث لهاتفك.<br>واحتفظ بمفاتيحك.",
      hero_lead:
        "مساعد صوتي وبصري مفتوح المصدر لأندرويد يعمل بمفاتيحك المجانية من Gemini Live أو OpenRouter أو Groq أو Ollama المحلي — بدون خادم وسيط، وبحجم 12.5\u00a0MB فقط (شامل محرك Wake Word الأوفلاين).",
      hero_cta_download: "تحميل APK · 12.5 MB",
      hero_cta_adb: "التثبيت عبر ADB",
      store_get_on: "احصل عليه من",
      spec_size: "حجم 12.5 MB",
      spec_live: "Gemini Live مجاني",
      spec_vt: "0/59 VirusTotal (v1.5.0)",
      spec_android: "أندرويد 11–16",
      orb_caption: "كرة الصوت والشاشة الحية",
      orb_pause: "إيقاف",
      orb_play: "تشغيل",
      sat_hud_label: "أستمع إليك…",
      sat_mem_title: "SQLite · محلي",
      sat_mem_sub: "صفر مزامنة سحابية",
      demo_title: "أربع حالات.<br>شريط تحكم واحد واضح.",
      demo_sub:
        "اضغط على أي فصل للانتقال فوراً إلى تلك اللحظة في هذا التسجيل الحقيقي لـ AirPilot v1.5.0 على أندرويد 15.",
      demo_badge: "تسجيل حقيقي من هاتف Xiaomi أندرويد 15 (HyperOS) · AirPilot v1.5.0",
      demo_pause: "إيقاف",
      demo_play: "تشغيل",
      demo_replay_aria: "إعادة تشغيل الفيديو",
      demo_mute_aria: "كتم الصوت",
      demo_unmute_aria: "تشغيل الصوت",
      state_listening_title: "0:00 · كلمة التنبيه والبصمة الصوتية",
      state_listening_desc:
        "يسجّل عبارة استيقاظ مخصصة محلياً عبر Silero VAD v5 وبصمة 96-D، ثم يظهر على الشاشة الرئيسية.",
      state_acting_title: "0:21 · يوتيوب والتحديث التلقائي",
      state_acting_desc:
        "يفتح يوتيوب ويتخطى الإعلان بدون لمس الشاشة، ويعرض تحديث v1.5.0 المحقّق ببصمة SHA-256 والقائمة الجديدة.",
      state_memory_title: "1:31 · التحكم في X والمؤقت",
      state_memory_desc:
        "يتصفح X بمؤشر AirPilot السماوي الحي، يكتب رداً، ويطلق مؤقت دقيقتين مباشرةً.",
      state_shield_title: "2:11 · Gmail وScreen AirPilot",
      state_shield_desc:
        "يكتب بريداً ثنائي اللغة في Gmail، يترجمه عبر شريط Screen AirPilot العائم، وينهي الجلسة بنقرة واحدة.",
      hud_listening: "أستمع إليك…",
      hud_acting: "جارٍ التنفيذ…",
      hud_memory: "تم استدعاء الذاكرة",
      hud_shield: "متوقف للموافقة",
      hud_stopped: "تم الإيقاف فورًا",
      os_date: "الأحد، 20 ديسمبر · القاهرة 24°",
      os_search_hint: "ابحث في التطبيقات أو الويب",
      app_whatsapp: "واتساب",
      app_youtube: "يوتيوب",
      app_mail: "البريد",
      app_maps: "الخرائط",
      app_settings: "الإعدادات",
      app_camera: "الكاميرا",
      app_calendar: "التقويم",
      launch_done: "تم الفتح في 180 ms — بدون تمرير",
      wa_title: "الدردشات",
      wa_chip_all: "الكل",
      wa_chip_unread: "غير مقروء",
      wa_chip_groups: "المجموعات",
      chat_ahmad: "أحمد حسن",
      chat_ahmad_msg: "ببعتلك ملاحظات الـ APK دلوقتي",
      chat_team: "فريق المنتج",
      chat_team_msg: "نسخة Android 15 عدّت الـ CI",
      chat_sara: "سارة عادل",
      chat_sara_msg: "سرعة الصوت بقت فورية",
      chat_mina: "مينا نبيل",
      chat_mina_msg: "شوف لقطة الشاشة في الـ PR",
      chat_ops: "العمليات السحابية",
      chat_ops_msg: "تم التحقق من v1.5.0",
      wa_nav_chats: "الدردشات",
      wa_nav_updates: "التحديثات",
      wa_nav_calls: "المكالمات",
      wa_online: "متصل الآن",
      wa_msg_in_1: "جرّبت الـ APK الجديد على أندرويد 11؟",
      wa_msg_in_2: "عرّفني لو الاختصارات العربية شغالة.",
      wa_msg_out_1: "تمام اتأكدت — بيفتح واتساب مباشرة في أقل من 200 ms.",
      wa_composer_hint: "رسالة",
      yt_title: "مشاهدة",
      yt_chip_all: "الكل",
      yt_chip_android: "أندرويد",
      yt_chip_agents: "وكلاء AI",
      yt_chip_ar: "عربي",
      yt_vid_1: "تحكم صوتي كامل لأندرويد بواجهة OLED",
      yt_vid_1_sub: "أوبن موبايل · 12 ألف مشاهدة",
      yt_vid_2: "ذاكرة SQLite محلية لوكلاء الهاتف",
      yt_vid_2_sub: "مجتمع المطورين · 8.4 ألف مشاهدة",
      yt_nav_home: "الرئيسية",
      yt_nav_shorts: "قصيرة",
      yt_nav_lib: "المكتبة",
      ans_card_label: "تم استدعاء الذاكرة",
      ans_card_body: "«تمام — استخدمت شريط البحث مباشرة بدون سكرول وفضّلت الرد باللهجة المصرية.»",
      bank_title: "تحويل فوري",
      bank_acct: "الحساب الجاري · •••• 4821",
      bank_redacted: "مخفي",
      bank_to_label: "المستلم",
      bank_to_name: "عمر خالد",
      bank_amt_label: "المبلغ",
      bank_note: "إيجار شهري",
      bank_otp_blocked: "حُجب OTP",
      bank_send_btn: "إرسال التحويل",
      step_listening_1: "يستمع للأمر الصوتي",
      step_listening_2: "يفتح واتساب مباشرة",
      step_listening_3: "فُتح في 180 ms",
      step_acting_1: "ينقر البحث (#4)",
      step_acting_2: "يبحث عن «أحمد»",
      step_acting_3: "فُتحت المحادثة",
      step_memory_1: "يقرأ ذاكرة SQLite",
      step_memory_2: "يتخطى السكرول للبحث",
      step_memory_3: "بطاقة الإجابة جاهزة",
      step_shield_1: "يقترب من زر التحويل",
      step_shield_2: "أوقفه درع الأمان",
      step_shield_3: "ينتظر قرارك",
      sim_voice_label: "أمر صوتي مباشر",
      sim_voice_quote: "«افتح واتساب وابحث عن أحمد»",
      sim_mem_quote: "مثبّت: «فضّل الردود باللهجة المصرية»",
      sim_mem_badge: "محلي فقط · محمي من حقن الأوامر",
      sim_mem_playbook: "خطة متعلَّمة: اضغط البحث مباشرة",
      sim_shield_label: "اعترضها OnDeviceSafetyGate",
      sim_shield_quote: "تأكيد الضغط على «إرسال التحويل»؟",
      sim_shield_badge: "حجب كلمات المرور وOTP والبنوك",
      sim_cancel: "إلغاء",
      sim_confirm: "سماح مرة",
      sim_cancelled_msg: "تم الحجب — أُلغي الإجراء بأمان.",
      sim_confirmed_msg: "معاينة فقط: تمت الموافقة على هذه النقرة.",
      stop_demo_msg: "توقفت الجلسة فورًا بلمسة المستخدم.",
      screens_title: "لقطات حقيقية على<br>Android 15.",
      screens_sub:
        "واجهات OLED حقيقية بهوامش كاملة وقوائم سفلية داكنة قابلة للبحث بدون أي نوافذ بيضاء مزعجة.",
      shot_welcome_t: "بداية OLED نقية",
      shot_welcome_d: "خلفية سوداء حقيقية مع كرة AirPilot المتحركة بدون ازدحام.",
      shot_providers_t: "قائمة اختيار المزوّدين",
      shot_providers_d:
        "قائمة سفلية داكنة بعرض الشاشة تشمل Gemini وOpenRouter وGroq وOllama والـ APIs المخصّصة.",
      shot_openrouter_t: "دخول OpenRouter بضغطة واحدة",
      shot_openrouter_d:
        "ربط OAuth PKCE مباشر من الهاتف بدون خادم خلفي أو أسرار عميل.",
      shot_models_t: "جلب الموديلات الحية تلقائيًا",
      shot_models_d:
        "يجلب الموديلات الفعّالة فور لصق المفتاح ويختار أسرع موديل صوتي تلقائيًا.",
      shot_access_t: "إعداد إمكانية الوصول الموجّه",
      shot_access_d:
        "يعرض تطبيقاتك المثبتة تدور حول المؤشر مع شرح الإعدادات المقيّدة لكل جهاز.",
      alt_welcome: "شاشة الترحيب في تطبيق AirPilot على أندرويد 15 مع الكرة المضيئة وزر ابدأ",
      alt_providers: "قائمة اختيار مزودي الذكاء الاصطناعي الداكنة بعرض الشاشة في AirPilot",
      alt_openrouter: "شاشة تسجيل الدخول عبر OpenRouter OAuth PKCE في AirPilot",
      alt_models: "قائمة اختيار موديلات Gemini Live الصوتية مع شارة LIVE",
      alt_access: "شاشة تفعيل إمكانية الوصول مع أيقونات التطبيقات المثبتة",
      compare_title: "لماذا AirPilot؟",
      compare_sub:
        "صُمّم ليكون خفيفًا ومجانيًا وموثوقًا بخصوصية كاملة ودعم عربي أصيل.",
      cmp_col_feature: "الميزة",
      cmp_col_paid: "الوكلاء المدفوعون",
      cmp_col_heavy: "النسخ الثقيلة متعددة الملفات",
      cmp_size: "حجم الـ APK الموحّد",
      cmp_size_paid: "تطبيق سحابي + اشتراك",
      cmp_size_heavy: "~63 MB مقسمة على 3 ملفات APK",
      cmp_voice: "صوت وشاشة لحظي",
      cmp_voice_ap: "مفتاح Gemini Live مجاني",
      cmp_voice_paid: "اشتراك شهري مدفوع",
      cmp_voice_heavy: "يتطلب مفتاح OpenAI مدفوع",
      cmp_android: "دعم أندرويد",
      cmp_android_ap: "أندرويد 11–16 (API 30+)",
      cmp_android_paid: "يختلف حسب الخدمة",
      cmp_android_heavy: "أندرويد 12+ (لقطات 14+)",
      cmp_memory: "الذاكرة المحلية",
      cmp_memory_ap: "SQLite + خطط التطبيقات",
      cmp_memory_paid: "مخزّنة على خادم الشركة",
      cmp_memory_heavy: "بلا ذاكرة بين الطلبات",
      cmp_arabic: "العربية RTL والاختصارات",
      cmp_arabic_ap: "RTL أصيل + open_app عربي",
      cmp_arabic_paid: "محدودة",
      cmp_arabic_heavy: "إنجليزي وصيني فقط",
      cmp_privacy: "الرخصة والشفافية",
      cmp_privacy_ap: "Apache 2.0 · موقّع · 0/59 VT",
      cmp_privacy_paid: "مغلق المصدر",
      cmp_privacy_heavy: "MIT مفتوح المصدر",
      install_title: "التثبيت والتحقق من v1.5.0.",
      install_sub:
        "ملف APK واحد موقّع يدعم أندرويد 11 حتى 16 — تحقّق من بصمة SHA-256 أو ثبّته فورًا عبر ADB.",
      inst_apk_title: "التثبيت المباشر على أندرويد",
      inst_apk_desc: "حمّل النسخة الموقّعة (12.54 MB، شاملة محرك Wake Word الأوفلاين) من GitHub Releases أو متجر Uptodown أو عبر Obtainium.",
      inst_apk_btn: "تحميل AirPilot v1.5.0",
      copy_sha: "نسخ SHA-256",
      copy_cmd: "نسخ الأمر",
      copied: "تم النسخ",
      inst_step_1:
        "إذا أوقف Google Play Protect التحميل من المتصفح: افتح <strong>متجر Play ← صورتك ← Play Protect ← الإعدادات</strong> وأوقف الفحص مؤقتًا.",
      inst_step_2: "ثبّت <strong>AirPilot.apk</strong> ثم أعد تشغيل Play Protect فورًا.",
      inst_step_3:
        "على أندرويد 13–16: افتح <strong>معلومات التطبيق ← ⋮ ← السماح بالإعدادات المقيّدة</strong>، ثم فعّل <strong>تحكم AirPilot</strong> في إمكانية الوصول.",
      inst_release_link: "ملاحظات الإصدار وSHA256SUMS",
      inst_vt_link: "VirusTotal 0/59 (v1.5.0)",
      inst_obtainium_link: "تثبيت وتحديث عبر Obtainium",
      inst_adb_title: "التثبيت بسطر واحد عبر ADB",
      inst_adb_desc: "يتجاوز تحذير Play Protect في المتصفح. وصّل الهاتف مع تفعيل USB debugging وشغّل الأمر المناسب لجهازك.",
      inst_providers_link: "دليل إعداد المزوّدين المجانيين",
      faq_title: "معلومات مهمة.",
      faq_sub: "إجابات حول المفاتيح المجانية وPlay Protect والأمان وتوافق الأجهزة.",
      faq_ask_link: "اسأل في GitHub Discussions",
      closing_title: "هاتفك، بصوتك.",
      closing_meta: "أندرويد 11–16 · v1.5.0",
      closing_notes: "ملاحظات الإصدار",
      faq_1_q: "هل AirPilot مجاني فعلًا؟",
      faq_1_a:
        "نعم. رخصته Apache 2.0 بدون اشتراك أو خادم وسيط. الصق مفتاح Google AI Studio المجاني لصوت وشاشة Gemini Live، أو سجّل بـ OpenRouter لموديلات <code>:free</code>، أو Groq، أو Ollama المحلي.",
      faq_2_q: "لماذا يظهر تحذير Play Protect عند التثبيت من المتصفح؟",
      faq_2_a:
        "ميزة Enhanced Fraud Protection في Google Play Protect تفحص أي APK محمّل خارج المتجر يطلب <code>BIND_ACCESSIBILITY_SERVICE</code>. يمكنك التحقق من البصمة والكود أو التثبيت بـ ADB، كما تم إرسال طلب مراجعة رسمي لجوجل.",
      faq_3_q: "كيف تُحمى كلمات المرور ورموز OTP وتطبيقات البنوك؟",
      faq_3_a:
        "المفاتيح مشفّرة داخل <code>AndroidKeyStore</code> (AES-256-GCM) مع إيقاف النسخ الاحتياطي السحابي. كما تُحجب حقول كلمات المرور وصناديق الأذونات وتطبيقات البنوك تلقائيًا مع تأكيد يدوي قبل الإرسال أو الحذف أو الدفع.",
      faq_4_q: "ما إصدارات أندرويد المدعومة؟",
      faq_4_a:
        "ملف APK واحد موحّد يدعم أندرويد 11 حتى 16 (API 30–36). يستخدم جسر InputMethod الأصيل على أندرويد 13+ ويعود تلقائيًا إلى <code>ACTION_SET_TEXT</code> و<code>ACTION_IME_ENTER</code> على أندرويد 11–12.",
      faq_5_q: "لماذا تتوقف الخدمة أحيانًا على Xiaomi / HyperOS؟",
      faq_5_a:
        "أنظمة التوفير القوية قد توقف ربط Accessibility عند تنظيف التطبيقات الأخيرة. يضم AirPilot v1.5.0 حماية مدمجة <strong>وضع الاستعداد الدائم + درع Recents Shield</strong> (يتجاوز زر المسح X تلقائيًا) وخيار إصلاح فوري خلال 0.1 ثانية عبر <strong><code>WRITE_SECURE_SETTINGS</code> / Shizuku</strong>. واحرص أيضًا على ضبط البطارية على <strong>بلا قيود</strong> وتفعيل <strong>التشغيل التلقائي</strong>.",
      faq_6_q: "هل يمكنني المساهمة بمزوّد جديد أو ترجمة؟",
      faq_6_a:
        "بكل سرور! راجع <a href=\"https://github.com/0PeterAdel/airpilot/issues?q=is%3Aissue+is%3Aopen+label%3A%22good+first+issue%22\" target=\"_blank\" rel=\"noopener noreferrer\">good first issues</a> وملف <a href=\"https://github.com/0PeterAdel/airpilot/blob/main/CONTRIBUTING.md\" target=\"_blank\" rel=\"noopener noreferrer\">CONTRIBUTING.md</a>. كل PR يشغّل الاختبارات والـ Lint تلقائيًا.",
      foot_releases: "الإصدارات",
      foot_discussions: "النقاشات",
      foot_security: "الأمان",
      foot_disclaimer:
        "AirPilot مشروع مفتوح المصدر مستقل وغير تابع لـ Google أو OpenAI أو OpenRouter أو Groq.",
    },
  };

  const DEMO_CHAPTERS = [
    { state: "listening", start: 0, end: 21 },
    { state: "acting", start: 21, end: 91 },
    { state: "memory", start: 91, end: 131 },
    { state: "shield", start: 131, end: 175.6 },
  ];

  let currentLang = "en";
  let toastTimer = null;
  let activeDemoState = "listening";
  const reducedMotionQuery = window.matchMedia("(prefers-reduced-motion: reduce)");
  let orbPaused = reducedMotionQuery.matches;
  let demoUserPaused = reducedMotionQuery.matches;
  let demoInView = true;

  const htmlEl = document.documentElement;
  const heroEl = document.getElementById("hero");
  const stickyBar = document.getElementById("sticky-bar");
  const langToggleBtns = Array.from(document.querySelectorAll("[data-lang-switch]"));
  const demoSection = document.getElementById("demo");
  const demoPhone = document.getElementById("demo-phone");
  const demoVideo = document.getElementById("demo-video");
  const demoReplayBtn = document.getElementById("demo-replay-btn");
  const demoPlayToggle = document.getElementById("demo-play-toggle");
  const demoPlayIcon = document.getElementById("demo-play-icon");
  const demoPlayLabel = document.getElementById("demo-play-label");
  const demoMuteToggle = document.getElementById("demo-mute-toggle");
  const demoMuteIcon = document.getElementById("demo-mute-icon");
  const demoStepLabel = document.getElementById("demo-step-label");
  const beatDots = Array.from(document.querySelectorAll(".beat-dot"));
  const stateTabs = Array.from(document.querySelectorAll(".state-tab"));
  const toastEl = document.getElementById("toast");
  const galleryImg = document.getElementById("gallery-img");
  const adbCmdEl = document.getElementById("adb-cmd");
  const orbToggleBtn = document.getElementById("orb-motion-toggle");
  const orbToggleIcon = document.getElementById("orb-toggle-icon");
  const orbToggleLabel = document.getElementById("orb-toggle-label");
  const heroCursorStage = document.getElementById("hero-cursor-stage");
  const heroCursorSpring = document.getElementById("hero-cursor-spring");
  const heroCursorPress = document.getElementById("hero-cursor-press");
  const heroCursorSvg = document.getElementById("hero-cursor-svg");

  function t(key) {
    return (I18N[currentLang] && I18N[currentLang][key]) || I18N.en[key] || key;
  }

  function showToast(msg) {
    clearTimeout(toastTimer);
    toastEl.textContent = msg;
    toastEl.setAttribute("data-open", "true");
    toastTimer = setTimeout(() => {
      toastEl.setAttribute("data-open", "false");
    }, 2200);
  }

  function formatTime(sec) {
    const safe = Math.max(0, Math.floor(Number.isFinite(sec) ? sec : 0));
    const m = Math.floor(safe / 60);
    const s = safe % 60;
    return `${m}:${String(s).padStart(2, "0")}`;
  }

  function getChapterForTime(sec) {
    for (let i = DEMO_CHAPTERS.length - 1; i >= 0; i--) {
      if (sec >= DEMO_CHAPTERS[i].start) return i;
    }
    return 0;
  }

  function syncDemoMuteToggle() {
    const muted = demoVideo ? demoVideo.muted : true;
    if (demoMuteToggle) {
      demoMuteToggle.setAttribute("aria-pressed", muted ? "true" : "false");
      demoMuteToggle.setAttribute("aria-label", muted ? t("demo_unmute_aria") : t("demo_mute_aria"));
    }
    if (demoMuteIcon) demoMuteIcon.setAttribute("href", muted ? "#ic-volume-off" : "#ic-volume");
  }

  function syncDemoPlayToggle() {
    const paused = demoVideo ? demoVideo.paused : demoUserPaused;
    if (demoPhone) demoPhone.setAttribute("data-paused", paused ? "true" : "false");
    if (demoPlayToggle) demoPlayToggle.setAttribute("aria-pressed", paused ? "true" : "false");
    if (demoPlayIcon) demoPlayIcon.setAttribute("href", paused ? "#ic-play" : "#ic-pause");
    if (demoPlayLabel) demoPlayLabel.textContent = paused ? t("demo_play") : t("demo_pause");
    if (demoReplayBtn) demoReplayBtn.setAttribute("aria-label", t("demo_replay_aria"));
    syncDemoMuteToggle();
  }

  function updateDemoTimeline() {
    const total = (demoVideo && Number.isFinite(demoVideo.duration) && demoVideo.duration > 0) ? demoVideo.duration : 175.6;
    const now = demoVideo ? demoVideo.currentTime : 0;
    const idx = getChapterForTime(now);
    const ch = DEMO_CHAPTERS[idx];
    activeDemoState = ch.state;

    stateTabs.forEach((tab, i) => {
      const isActive = i === idx;
      tab.setAttribute("aria-selected", isActive ? "true" : "false");
      tab.setAttribute("aria-pressed", isActive ? "true" : "false");
      if (isActive) {
        const span = Math.max(0.1, (i === DEMO_CHAPTERS.length - 1 ? total : ch.end) - ch.start);
        const pct = Math.max(0, Math.min(1, (now - ch.start) / span));
        tab.style.setProperty("--tab-progress", pct.toFixed(3));
      } else {
        tab.style.setProperty("--tab-progress", "0");
      }
    });

    beatDots.forEach((dot, i) => {
      dot.setAttribute("data-active", i <= Math.min(idx, beatDots.length - 1) ? "true" : "false");
    });

    if (demoStepLabel) {
      demoStepLabel.textContent = `${formatTime(now)} / ${formatTime(total)}`;
    }
  }

  function playDemoVideo() {
    if (!demoVideo) return;
    const p = demoVideo.play();
    if (p && typeof p.catch === "function") p.catch(() => syncDemoPlayToggle());
  }

  function runDemoSequence() {
    if (!demoVideo) return;
    if (demoUserPaused || reducedMotionQuery.matches || !demoInView) {
      demoVideo.pause();
    } else {
      playDemoVideo();
    }
    syncDemoPlayToggle();
  }

  function setDemoState(state, syncUrl = true) {
    const chapter = DEMO_CHAPTERS.find((c) => c.state === state) || DEMO_CHAPTERS[0];
    activeDemoState = chapter.state;
    if (demoVideo) {
      try {
        demoVideo.currentTime = chapter.start;
      } catch (_) {}
      demoUserPaused = false;
      playDemoVideo();
    }
    updateDemoTimeline();
    syncDemoPlayToggle();

    if (syncUrl) {
      const url = new URL(window.location.href);
      url.searchParams.set("state", chapter.state);
      history.replaceState(null, "", url.toString());
    }
  }

  function applyLang(lang, persist = true) {
    currentLang = lang === "ar" ? "ar" : "en";
    htmlEl.lang = currentLang;
    htmlEl.dir = currentLang === "ar" ? "rtl" : "ltr";
    document.title = t("page_title");

    document.querySelectorAll("[data-i18n]").forEach((el) => {
      const key = el.getAttribute("data-i18n");
      const val = (I18N[currentLang] && I18N[currentLang][key]) ?? I18N.en[key];
      if (val == null) return;
      if (val.includes("<")) {
        el.innerHTML = val;
      } else {
        el.textContent = val;
      }
    });

    langToggleBtns.forEach((btn) => {
      btn.textContent = t("lang_btn");
      btn.setAttribute("aria-label", t("lang_btn_aria"));
    });
    if (orbToggleLabel) orbToggleLabel.textContent = orbPaused ? t("orb_play") : t("orb_pause");
    syncDemoPlayToggle();
    updateDemoTimeline();

    shotLayers.forEach((layer) => {
      const altKey = layer.getAttribute("data-alt-key");
      if (altKey) layer.alt = t(altKey);
    });

    if (persist) {
      try {
        localStorage.setItem("airpilot_lang", currentLang);
      } catch (_) {}
      const url = new URL(window.location.href);
      url.searchParams.set("lang", currentLang);
      history.replaceState(null, "", url.toString());
    }

    if (window.ScrollTrigger) {
      requestAnimationFrame(() => window.ScrollTrigger.refresh());
    }
  }

  /* Safe Umami Analytics Helper (no-op if script is absent or blocked) */
  function trackEvent(name, data) {
    try {
      if (typeof window.umami !== "undefined" && typeof window.umami.track === "function") {
        if (data && Object.keys(data).length > 0) {
          window.umami.track(name, data);
        } else {
          window.umami.track(name);
        }
      }
    } catch (_) {}
  }

  /* Language Toggle (Hero nav + Scrolled sticky bar) */
  langToggleBtns.forEach((btn) => {
    btn.addEventListener("click", () => {
      const nextLang = currentLang === "en" ? "ar" : "en";
      applyLang(nextLang);
      trackEvent("lang_switch", { to: nextLang });
    });
  });

  /* Scrolled Sticky Bar Observer (appears cleanly only after leaving Hero) */
  if ("IntersectionObserver" in window && heroEl && stickyBar) {
    const heroObs = new IntersectionObserver(
      (entries) => {
        entries.forEach((entry) => {
          const scrolled = !entry.isIntersecting;
          stickyBar.setAttribute("data-scrolled", scrolled ? "true" : "false");
          stickyBar.setAttribute("aria-hidden", scrolled ? "false" : "true");
          stickyBar.querySelectorAll("a, button").forEach((el) => {
            el.setAttribute("tabindex", scrolled ? "0" : "-1");
          });
        });
      },
      { threshold: 0.08 },
    );
    heroObs.observe(heroEl);
  }

  /* Interactive Video Chapter Tabs (click + arrow keys) */
  stateTabs.forEach((tab, idx) => {
    tab.addEventListener("click", () => setDemoState(tab.getAttribute("data-state")));
    tab.addEventListener("keydown", (e) => {
      let nextIdx = idx;
      if (e.key === "ArrowDown" || e.key === "ArrowRight") nextIdx = (idx + 1) % stateTabs.length;
      else if (e.key === "ArrowUp" || e.key === "ArrowLeft") nextIdx = (idx - 1 + stateTabs.length) % stateTabs.length;
      else if (e.key === "Home") nextIdx = 0;
      else if (e.key === "End") nextIdx = stateTabs.length - 1;
      else return;
      e.preventDefault();
      stateTabs[nextIdx].focus();
      setDemoState(stateTabs[nextIdx].getAttribute("data-state"));
    });
  });

  /* Video Events & Playback Controls */
  if (demoVideo) {
    demoVideo.addEventListener("timeupdate", updateDemoTimeline);
    demoVideo.addEventListener("loadedmetadata", updateDemoTimeline);
    demoVideo.addEventListener("play", syncDemoPlayToggle);
    demoVideo.addEventListener("pause", syncDemoPlayToggle);
    demoVideo.addEventListener("click", () => {
      if (demoVideo.paused) {
        demoUserPaused = false;
        playDemoVideo();
      } else {
        demoUserPaused = true;
        demoVideo.pause();
      }
      syncDemoPlayToggle();
    });
  }

  if (demoReplayBtn) {
    demoReplayBtn.addEventListener("click", () => {
      demoUserPaused = false;
      if (demoVideo) {
        demoVideo.currentTime = 0;
        playDemoVideo();
      }
      updateDemoTimeline();
      syncDemoPlayToggle();
    });
  }

  if (demoPlayToggle) {
    demoPlayToggle.addEventListener("click", () => {
      if (!demoVideo) return;
      if (demoVideo.paused) {
        demoUserPaused = false;
        playDemoVideo();
      } else {
        demoUserPaused = true;
        demoVideo.pause();
      }
      syncDemoPlayToggle();
    });
  }

  if (demoMuteToggle) {
    demoMuteToggle.addEventListener("click", () => {
      if (!demoVideo) return;
      demoVideo.muted = !demoVideo.muted;
      syncDemoMuteToggle();
    });
  }

  /* Pause demo video when scrolled out of view */
  if ("IntersectionObserver" in window && demoSection && demoVideo) {
    const observer = new IntersectionObserver(
      (entries) => {
        entries.forEach((entry) => {
          const nextInView = entry.isIntersecting;
          if (nextInView !== demoInView) {
            demoInView = nextInView;
            runDemoSequence();
          }
        });
      },
      { threshold: 0.12 },
    );
    observer.observe(demoSection);
  }

  /* Screenshot Gallery — Automatic Scroll-Driven Showcase + Click Jump */
  const shotTabs = Array.from(document.querySelectorAll(".shot-tab"));
  const shotLayers = Array.from(document.querySelectorAll(".shot-layer"));
  const shotCounter = document.getElementById("shot-counter");
  const screensSection = document.getElementById("screens");
  const screensPlinth = document.querySelector(".screens-plinth");
  let activeShotIndex = 0;
  let scrollSpyLockedUntil = 0;
  let shotScrollRaf = null;

  function selectShot(index) {
    const safeIdx = Math.max(0, Math.min(shotTabs.length - 1, index));
    activeShotIndex = safeIdx;
    shotTabs.forEach((tab, i) => {
      tab.setAttribute("aria-selected", i === safeIdx ? "true" : "false");
    });
    shotLayers.forEach((layer, i) => {
      layer.setAttribute("data-active", i === safeIdx ? "true" : "false");
    });
    if (shotCounter) {
      shotCounter.textContent = `${String(safeIdx + 1).padStart(2, "0")} / ${String(shotTabs.length).padStart(2, "0")}`;
    }
  }

  function updateShotFromScroll() {
    shotScrollRaf = null;
    if (!screensSection || !shotTabs.length) return;
    if (Date.now() < scrollSpyLockedUntil) return;
    const secRect = screensSection.getBoundingClientRect();
    if (secRect.bottom < 0 || secRect.top > window.innerHeight * 1.1) return;

    let activationY = window.innerHeight * 0.46;
    if (window.innerWidth <= 960 && screensPlinth) {
      const pRect = screensPlinth.getBoundingClientRect();
      activationY = Math.min(window.innerHeight * 0.72, Math.max(pRect.bottom + 72, window.innerHeight * 0.48));
    }

    let bestIdx = activeShotIndex;
    let bestDist = Infinity;
    shotTabs.forEach((tab, i) => {
      const r = tab.getBoundingClientRect();
      const center = r.top + r.height * 0.5;
      const dist = Math.abs(center - activationY);
      if (dist < bestDist) {
        bestDist = dist;
        bestIdx = i;
      }
    });
    if (bestIdx !== activeShotIndex) {
      selectShot(bestIdx);
    }
  }

  function scheduleShotScrollUpdate() {
    if (shotScrollRaf !== null) return;
    shotScrollRaf = requestAnimationFrame(updateShotFromScroll);
  }

  window.addEventListener("scroll", scheduleShotScrollUpdate, { passive: true });
  window.addEventListener("resize", scheduleShotScrollUpdate, { passive: true });

  shotTabs.forEach((tab, idx) => {
    tab.addEventListener("click", () => {
      selectShot(idx);
      scrollSpyLockedUntil = Date.now() + 600;
      const offsetTop = window.innerWidth <= 960 && screensPlinth
        ? screensPlinth.getBoundingClientRect().bottom + 24
        : window.innerHeight * 0.36;
      const targetY = window.scrollY + tab.getBoundingClientRect().top - offsetTop;
      window.scrollTo({ top: Math.max(0, targetY), behavior: reducedMotionQuery.matches ? "auto" : "smooth" });
    });
  });

  // Ensure initial active shot & alt texts are synced
  selectShot(0);
  updateShotFromScroll();

  /* ADB OS Tabs */
  let activeOs = "unix";
  const osTabs = Array.from(document.querySelectorAll(".os-tab"));
  osTabs.forEach((tab) => {
    tab.addEventListener("click", () => {
      const os = tab.getAttribute("data-os") === "win" ? "win" : "unix";
      activeOs = os;
      osTabs.forEach((b) => b.setAttribute("aria-selected", b === tab ? "true" : "false"));
      adbCmdEl.textContent = ADB_COMMANDS[os] || ADB_COMMANDS.unix;
    });
  });

  /* Copy Buttons */
  document.querySelectorAll("[data-copy-target]").forEach((btn) => {
    const labelSpan = btn.querySelector("span");
    let resetTimer = null;
    btn.addEventListener("click", async () => {
      const targetId = btn.getAttribute("data-copy-target");
      const target = document.getElementById(targetId);
      if (!target) return;
      if (targetId === "adb-cmd") {
        trackEvent("copy_adb_install", { os: activeOs });
      } else if (targetId === "apk-hash") {
        trackEvent("copy_sha256");
      }
      const text = target.textContent.trim();
      const origKey = labelSpan ? labelSpan.getAttribute("data-i18n") : null;
      try {
        await navigator.clipboard.writeText(text);
        btn.setAttribute("data-copied", "true");
        if (labelSpan) labelSpan.textContent = t("copied");
        showToast(t("copied"));
        clearTimeout(resetTimer);
        resetTimer = setTimeout(() => {
          btn.removeAttribute("data-copied");
          if (labelSpan && origKey) labelSpan.textContent = t(origKey);
        }, 1800);
      } catch (_) {
        showToast(text.slice(0, 28) + "…");
      }
    });
  });

  /* In-page Install Scroll CTAs (tracked via JS so smooth anchor scroll is untouched) */
  document.querySelectorAll("[data-track-cta]").forEach((el) => {
    el.addEventListener("click", () => {
      trackEvent("cta_scroll_install", { source: el.getAttribute("data-track-cta") || "unknown" });
    });
  });

  /* Dynamic FAQ Answer Links (issues / CONTRIBUTING.md) */
  const faqSection = document.getElementById("faq");
  if (faqSection) {
    faqSection.addEventListener("click", (e) => {
      const link = e.target && e.target.closest ? e.target.closest("a") : null;
      if (!link || link.hasAttribute("data-umami-event")) return;
      const href = link.getAttribute("href") || "";
      if (href.includes("github.com/0PeterAdel/airpilot")) {
        trackEvent("github_contribute", {
          target: href.includes("CONTRIBUTING") ? "contributing" : "issues",
        });
      }
    });
  }

  /* Sculptural Rounded 3D Cursor — Damped Spring Physics & Interactive Click Pulse */
  const spring = {
    x: 0,
    y: 0,
    r: 0,
    vx: 0,
    vy: 0,
    vr: 0,
    tx: 0,
    ty: 0,
    tr: 0,
    rafId: null,
    lastTime: 0,
  };
  let pressTimer = null;

  function stopSpringLoop() {
    if (spring.rafId !== null) {
      cancelAnimationFrame(spring.rafId);
      spring.rafId = null;
    }
    spring.lastTime = 0;
  }

  function tickSpring(now) {
    if (!heroCursorSpring || orbPaused || reducedMotionQuery.matches) {
      stopSpringLoop();
      return;
    }
    const dt = spring.lastTime ? Math.min((now - spring.lastTime) / 1000, 0.032) : 0.016;
    spring.lastTime = now;

    // Critically damped harmonic spring (stiffness 140, damping 22)
    const k = 140;
    const d = 22;

    const ax = (spring.tx - spring.x) * k - spring.vx * d;
    const ay = (spring.ty - spring.y) * k - spring.vy * d;
    const ar = (spring.tr - spring.r) * k - spring.vr * d;

    spring.vx += ax * dt;
    spring.vy += ay * dt;
    spring.vr += ar * dt;

    spring.x += spring.vx * dt;
    spring.y += spring.vy * dt;
    spring.r += spring.vr * dt;

    heroCursorSpring.style.transform = `translate3d(${spring.x.toFixed(2)}px, ${spring.y.toFixed(2)}px, 0) rotate(${spring.r.toFixed(2)}deg)`;

    const settled =
      Math.abs(spring.tx - spring.x) < 0.05 &&
      Math.abs(spring.ty - spring.y) < 0.05 &&
      Math.abs(spring.tr - spring.r) < 0.03 &&
      Math.abs(spring.vx) < 0.05 &&
      Math.abs(spring.vy) < 0.05 &&
      Math.abs(spring.vr) < 0.03;

    if (settled) {
      spring.x = spring.tx;
      spring.y = spring.ty;
      spring.r = spring.tr;
      spring.vx = 0;
      spring.vy = 0;
      spring.vr = 0;
      heroCursorSpring.style.transform = `translate3d(${spring.x.toFixed(2)}px, ${spring.y.toFixed(2)}px, 0) rotate(${spring.r.toFixed(2)}deg)`;
      stopSpringLoop();
      return;
    }

    spring.rafId = requestAnimationFrame(tickSpring);
  }

  function wakeSpring() {
    if (!heroCursorSpring || orbPaused || reducedMotionQuery.matches) return;
    if (spring.rafId === null) {
      spring.lastTime = 0;
      spring.rafId = requestAnimationFrame(tickSpring);
    }
  }

  function triggerCursorRipple() {
    if (!heroCursorSvg || orbPaused || reducedMotionQuery.matches) return;
    heroCursorSvg.removeAttribute("data-ripple");
    void heroCursorSvg.getBoundingClientRect();
    heroCursorSvg.setAttribute("data-ripple", "true");
  }

  function pulseHeroCursor() {
    if (heroCursorPress) {
      heroCursorPress.setAttribute("data-pressing", "true");
      clearTimeout(pressTimer);
      pressTimer = setTimeout(() => {
        heroCursorPress.removeAttribute("data-pressing");
      }, 115);
    }
    triggerCursorRipple();
  }

  function syncOrbToggleUi() {
    document.body.setAttribute("data-orb-paused", orbPaused ? "true" : "false");
    if (orbToggleBtn) orbToggleBtn.setAttribute("aria-pressed", orbPaused ? "true" : "false");
    if (orbToggleIcon) orbToggleIcon.setAttribute("href", orbPaused ? "#ic-play" : "#ic-pause");
    if (orbToggleLabel) orbToggleLabel.textContent = orbPaused ? t("orb_play") : t("orb_pause");
    if (orbPaused) {
      spring.tx = 0;
      spring.ty = 0;
      spring.tr = 0;
      spring.x = 0;
      spring.y = 0;
      spring.r = 0;
      spring.vx = 0;
      spring.vy = 0;
      spring.vr = 0;
      stopSpringLoop();
      if (heroCursorSpring) {
        heroCursorSpring.style.transform = "translate3d(0, 0, 0) rotate(0deg)";
      }
      if (heroCursorSvg) {
        heroCursorSvg.removeAttribute("data-ripple");
      }
    }
  }

  if (orbToggleBtn) {
    orbToggleBtn.addEventListener("click", () => {
      orbPaused = !orbPaused;
      syncOrbToggleUi();
    });
  }

  reducedMotionQuery.addEventListener("change", (e) => {
    orbPaused = e.matches;
    demoUserPaused = e.matches;
    syncOrbToggleUi();
    syncDemoPlayToggle();
    runDemoSequence();
  });

  if (heroCursorStage) {
    heroCursorStage.addEventListener("click", pulseHeroCursor);
    heroCursorStage.addEventListener("keydown", (e) => {
      if (e.key === "Enter" || e.key === " ") {
        e.preventDefault();
        pulseHeroCursor();
      }
    });

    if (window.matchMedia("(hover: hover) and (pointer: fine)").matches) {
      heroCursorStage.addEventListener("pointermove", (e) => {
        if (orbPaused || reducedMotionQuery.matches || window.innerWidth <= 960) return;
        const rect = heroCursorStage.getBoundingClientRect();
        const dx = (e.clientX - (rect.left + rect.width / 2)) / (rect.width / 2);
        const dy = (e.clientY - (rect.top + rect.height / 2)) / (rect.height / 2);
        spring.tx = Math.max(-1, Math.min(1, dx)) * 18;
        spring.ty = Math.max(-1, Math.min(1, dy)) * 14;
        spring.tr = Math.max(-1, Math.min(1, dx)) * 5.5;
        wakeSpring();
      });

      heroCursorStage.addEventListener("pointerleave", () => {
        spring.tx = 0;
        spring.ty = 0;
        spring.tr = 0;
        wakeSpring();
      });
    }
  }

  /* Subtle arrival nose-tip ripple right after cursor settles */
  if (!orbPaused && !reducedMotionQuery.matches) {
    setTimeout(() => {
      if (!orbPaused && !reducedMotionQuery.matches) triggerCursorRipple();
    }, 820);
  }

  /* Restrained GSAP 3 + ScrollTrigger Choreography (GPU transform/opacity only) */
  if (window.gsap && window.ScrollTrigger) {
    window.gsap.registerPlugin(window.ScrollTrigger);
    const mm = window.gsap.matchMedia();
    mm.add("(prefers-reduced-motion: no-preference)", () => {
      const heroTl = window.gsap.timeline({ defaults: { ease: "power3.out", clearProps: "transform,opacity" } });
      heroTl
        .from(".hero-title, .hero-lead, .hero-ctas, .hero-facts", {
          y: 16,
          opacity: 0,
          duration: 0.56,
          stagger: 0.055,
        })
        .from(
          ".hero-phone-wrap",
          {
            y: 26,
            opacity: 0,
            duration: 0.72,
          },
          0.08,
        )
        .from(
          ".hero-cursor-stage",
          {
            x: 18,
            y: 14,
            scale: 0.94,
            opacity: 0,
            duration: 0.6,
          },
          0.22,
        );

      ["#demo", "#screens", "#compare", "#install", "#faq"].forEach((sel) => {
        const section = document.querySelector(sel);
        if (!section) return;
        const targets = section.querySelectorAll(".section-head, .editorial-row, .demo-stage-plinth, .table-wrap, .install-grid, .faq-grid");
        if (!targets.length) return;
        window.gsap.from(targets, {
          y: 18,
          opacity: 0,
          duration: 0.58,
          stagger: 0.07,
          ease: "power3.out",
          clearProps: "transform,opacity",
          scrollTrigger: {
            trigger: section,
            start: "top 85%",
            once: true,
          },
        });
      });

      const closingPhone = document.querySelector(".closing-phone-wrap");
      if (closingPhone) {
        window.gsap.from(closingPhone, {
          y: 28,
          ease: "none",
          scrollTrigger: {
            trigger: "#get-app",
            start: "top 88%",
            end: "center 55%",
            scrub: 0.5,
          },
        });
      }

      if (document.fonts && document.fonts.ready) {
        document.fonts.ready.then(() => window.ScrollTrigger.refresh());
      }
    });
  }

  /* Initial state from URL / route / localStorage / browser locale */
  const params = new URLSearchParams(window.location.search);
  const isArabicPath = /\/ar(?:\/(?:index\.html)?)?$/.test(window.location.pathname);
  let startLang = params.get("lang");
  if (startLang !== "ar" && startLang !== "en") {
    startLang = null;
  }
  if (!startLang && isArabicPath) {
    startLang = "ar";
  }
  if (!startLang) {
    try {
      startLang = localStorage.getItem("airpilot_lang");
    } catch (_) {}
  }
  if (!startLang) {
    const langs =
      Array.isArray(navigator.languages) && navigator.languages.length
        ? navigator.languages
        : [navigator.language || ""];
    if (langs.some((l) => typeof l === "string" && l.toLowerCase().startsWith("ar"))) {
      startLang = "ar";
    }
  }

  const startState = params.get("state");
  if (startState && ["listening", "acting", "memory", "shield"].includes(startState)) {
    activeDemoState = startState;
  }

  applyLang(startLang === "ar" ? "ar" : "en", false);
  setDemoState(activeDemoState, false);
  syncOrbToggleUi();
  syncDemoPlayToggle();
})();
