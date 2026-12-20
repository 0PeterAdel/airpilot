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

  const HASH_V120 = "18fd389bbcdba66373dac249ca016c9cdde390633118c5a09c89079306b82485";
  const ADB_COMMANDS = {
    unix: `curl -fL "https://github.com/0PeterAdel/airpilot/releases/download/v1.2.0/AirPilot.apk" -o ~/Downloads/AirPilot.apk && echo "${HASH_V120}  $HOME/Downloads/AirPilot.apk" | sha256sum -c - && adb install -r ~/Downloads/AirPilot.apk`,
    win: `curl.exe -fL "https://github.com/0PeterAdel/airpilot/releases/download/v1.2.0/AirPilot.apk" -o "$env:USERPROFILE\\Downloads\\AirPilot.apk"; if ($?) { adb install -r "$env:USERPROFILE\\Downloads\\AirPilot.apk" }`,
  };

  const I18N = {
    en: {
      page_title: "AirPilot — Open-source Android voice & vision agent",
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
        "An open-source Android voice and vision agent that runs on your own free Gemini Live, OpenRouter, Groq, or local Ollama keys. No proxy server. 850 KB total.",
      hero_cta_download: "Download APK · 850 KB",
      hero_cta_adb: "Install via ADB",
      spec_size: "0.83 MB APK",
      spec_live: "Free Gemini Live",
      spec_vt: "0/65 VirusTotal (v1.2.0)",
      spec_android: "Android 11–16",
      orb_caption: "Live voice & screen orb",
      orb_pause: "Pause",
      orb_play: "Play",
      sat_hud_label: "Listening…",
      sat_mem_title: "SQLite · On-device",
      sat_mem_sub: "0 cloud sync",
      demo_title: "Four states.<br>One clear HUD.",
      demo_sub:
        "Switch states below to see how AirPilot listens, acts across apps, recalls local memory, and pauses before risky taps.",
      demo_badge: "Interactive scripted UI simulation · Local Accessibility + Gemini Live",
      demo_pause: "Pause",
      demo_play: "Play",
      demo_replay_aria: "Replay animation",
      state_listening_title: "Listening",
      state_listening_desc:
        "Real-time Gemini Live voice with 5-band FFT bars and bilingual open_app shortcuts that skip home-screen swiping.",
      state_acting_title: "Acting",
      state_acting_desc:
        "Compound macros, deep-links, event-driven UI settle, and adaptive 512p frames keep actions fast even on slow connections.",
      state_memory_title: "Memory",
      state_memory_desc:
        "Private SQLite database stores preferences and learned app playbooks on your phone — zero cloud memory sync.",
      state_shield_title: "Safety Shield",
      state_shield_desc:
        "Asks before Send, Delete, or Pay actions, and automatically excludes password fields, OTPs, and banking apps.",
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
      chat_ops_msg: "Release v1.2.0 verified",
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
      cmp_privacy_ap: "Apache 2.0 · CI-signed · 0/65 VT",
      cmp_privacy_paid: "Closed source",
      cmp_privacy_heavy: "MIT open source",
      install_title: "Install and verify v1.2.0.",
      install_sub:
        "One signed universal APK for Android 11 through 16. Verify its SHA-256 checksum or install directly via ADB.",
      inst_apk_title: "Install directly on Android",
      inst_apk_desc: "Download the signed release binary (850 KB) directly from GitHub Releases.",
      inst_apk_btn: "Download AirPilot v1.2.0",
      copy_sha: "Copy SHA-256",
      copy_cmd: "Copy command",
      copied: "Copied",
      inst_step_1:
        "If Google Play Protect pauses a browser download, open <strong>Play Store → Profile → Play Protect → Settings</strong> and turn off scanning temporarily.",
      inst_step_2: "Install <strong>AirPilot.apk</strong>, then turn Play Protect right back on.",
      inst_step_3:
        "On Android 13–16: open <strong>App info → ⋮ → Allow restricted settings</strong>, then enable <strong>AirPilot Controls</strong> in Accessibility.",
      inst_release_link: "Release notes & SHA256SUMS",
      inst_vt_link: "VirusTotal 0/65 (v1.2.0)",
      inst_obtainium_link: "Install via Obtainium ↗",
      inst_adb_title: "One-line ADB install",
      inst_adb_desc: "Bypasses the browser Play Protect prompt. Connect your phone with USB debugging enabled and run the command for your computer.",
      inst_providers_link: "Free provider setup guide",
      faq_title: "Good to know.",
      faq_sub: "Answers on free API keys, Play Protect, security, and device compatibility.",
      faq_ask_link: "Ask on GitHub Discussions",
      closing_title: "Your phone, on voice.",
      closing_meta: "Android 11–16 · v1.2.0",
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
        "Aggressive OEM task killers kill Accessibility binders when an app is swiped from Recents. Set Battery to <strong>No restrictions</strong>, enable <strong>Autostart</strong>, and lock AirPilot in Recents for uninterrupted access.",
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
      page_title: "AirPilot — مساعد صوتي وبصري مفتوح المصدر لأندرويد",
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
        "مساعد صوتي وبصري مفتوح المصدر لأندرويد يعمل بمفاتيحك المجانية من Gemini Live أو OpenRouter أو Groq أو Ollama المحلي — بدون خادم وسيط، وبحجم 850\u00a0KB فقط.",
      hero_cta_download: "تحميل APK · 850 KB",
      hero_cta_adb: "التثبيت عبر ADB",
      spec_size: "حجم 0.83 MB",
      spec_live: "Gemini Live مجاني",
      spec_vt: "0/65 VirusTotal (v1.2.0)",
      spec_android: "أندرويد 11–16",
      orb_caption: "كرة الصوت والشاشة الحية",
      orb_pause: "إيقاف",
      orb_play: "تشغيل",
      sat_hud_label: "أستمع إليك…",
      sat_mem_title: "SQLite · محلي",
      sat_mem_sub: "صفر مزامنة سحابية",
      demo_title: "أربع حالات.<br>شريط تحكم واحد واضح.",
      demo_sub:
        "بدّل بين الحالات لترى كيف يستمع AirPilot وينفّذ داخل التطبيقات ويتذكّر تفضيلاتك محليًا ويتوقف قبل الخطوات الحساسة.",
      demo_badge: "معاينة تفاعلية مكتوبة لمحاكاة الواجهة · إمكانية الوصول + Gemini Live",
      demo_pause: "إيقاف",
      demo_play: "تشغيل",
      demo_replay_aria: "إعادة تشغيل المحاكاة",
      state_listening_title: "الاستماع الحي",
      state_listening_desc:
        "صوت Gemini Live لحظي مع أشرطة FFT واختصارات open_app بالعربي والإنجليزي بدون التمرير عبر صفحات الشاشة.",
      state_acting_title: "التنفيذ الدقيق",
      state_acting_desc:
        "أدوات مركّبة وروابط عميقة واستقرار فوري بالحدث مع ضغط تكيّفي للفريمات حتى على الإنترنت البطيء.",
      state_memory_title: "الذاكرة المحلية",
      state_memory_desc:
        "قاعدة SQLite خاصة تحفظ تفضيلاتك وخطط التطبيقات على هاتفك فقط — صفر مزامنة سحابية.",
      state_shield_title: "درع حماية البنوك",
      state_shield_desc:
        "يستأذنك قبل الإرسال أو الحذف أو الدفع، ويحجب كلمات المرور ورموز OTP وتطبيقات البنوك تلقائيًا.",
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
      chat_ops_msg: "تم التحقق من v1.2.0",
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
      cmp_privacy_ap: "Apache 2.0 · موقّع · 0/65 VT",
      cmp_privacy_paid: "مغلق المصدر",
      cmp_privacy_heavy: "MIT مفتوح المصدر",
      install_title: "التثبيت والتحقق من v1.2.0.",
      install_sub:
        "ملف APK واحد موقّع يدعم أندرويد 11 حتى 16 — تحقّق من بصمة SHA-256 أو ثبّته فورًا عبر ADB.",
      inst_apk_title: "التثبيت المباشر على أندرويد",
      inst_apk_desc: "حمّل النسخة الموقّعة (850 KB) مباشرة من صفحة GitHub Releases.",
      inst_apk_btn: "تحميل AirPilot v1.2.0",
      copy_sha: "نسخ SHA-256",
      copy_cmd: "نسخ الأمر",
      copied: "تم النسخ",
      inst_step_1:
        "إذا أوقف Google Play Protect التحميل من المتصفح: افتح <strong>متجر Play ← صورتك ← Play Protect ← الإعدادات</strong> وأوقف الفحص مؤقتًا.",
      inst_step_2: "ثبّت <strong>AirPilot.apk</strong> ثم أعد تشغيل Play Protect فورًا.",
      inst_step_3:
        "على أندرويد 13–16: افتح <strong>معلومات التطبيق ← ⋮ ← السماح بالإعدادات المقيّدة</strong>، ثم فعّل <strong>تحكم AirPilot</strong> في إمكانية الوصول.",
      inst_release_link: "ملاحظات الإصدار وSHA256SUMS",
      inst_vt_link: "VirusTotal 0/65 (v1.2.0)",
      inst_obtainium_link: "تثبيت بضغطة عبر Obtainium ↗",
      inst_adb_title: "التثبيت بسطر واحد عبر ADB",
      inst_adb_desc: "يتجاوز تحذير Play Protect في المتصفح. وصّل الهاتف مع تفعيل USB debugging وشغّل الأمر المناسب لجهازك.",
      inst_providers_link: "دليل إعداد المزوّدين المجانيين",
      faq_title: "معلومات مهمة.",
      faq_sub: "إجابات حول المفاتيح المجانية وPlay Protect والأمان وتوافق الأجهزة.",
      faq_ask_link: "اسأل في GitHub Discussions",
      closing_title: "هاتفك، بصوتك.",
      closing_meta: "أندرويد 11–16 · v1.2.0",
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
        "أنظمة التوفير القوية قد توقف ربط Accessibility عند إزالة التطبيق من القائمة. اضبط البطارية على <strong>بلا قيود</strong> وفعّل <strong>التشغيل التلقائي</strong> واقفل AirPilot في قائمة التطبيقات الحديثة.",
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

  const HUD_META = {
    listening: "180ms",
    acting: "+180ms",
    memory: "SQLite",
    shield: "Blocked",
  };

  let currentLang = "en";
  let toastTimer = null;
  let activeDemoState = "listening";
  const reducedMotionQuery = window.matchMedia("(prefers-reduced-motion: reduce)");
  let orbPaused = reducedMotionQuery.matches;
  let demoAutoPaused = reducedMotionQuery.matches;
  let demoInView = true;
  let demoRunToken = 0;
  let demoTimers = [];

  const htmlEl = document.documentElement;
  const heroEl = document.getElementById("hero");
  const stickyBar = document.getElementById("sticky-bar");
  const langToggleBtns = Array.from(document.querySelectorAll("[data-lang-switch]"));
  const demoSection = document.getElementById("demo");
  const demoPhone = document.getElementById("demo-phone");
  const hudLabel = document.getElementById("hud-label");
  const hudMeta = document.getElementById("hud-meta");
  const hudStopBtn = document.getElementById("hud-stop-btn");
  const hudStopFeedback = document.getElementById("hud-stop-feedback");
  const simShieldFeedback = document.getElementById("sim-shield-feedback");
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

  /* Phone simulator elements */
  const demoCursor = document.getElementById("demo-cursor");
  const demoRipple = document.getElementById("demo-ripple");
  const demoReplayBtn = document.getElementById("demo-replay-btn");
  const demoPlayToggle = document.getElementById("demo-play-toggle");
  const demoPlayIcon = document.getElementById("demo-play-icon");
  const demoPlayLabel = document.getElementById("demo-play-label");
  const demoStepLabel = document.getElementById("demo-step-label");
  const beatDots = Array.from(document.querySelectorAll(".beat-dot"));
  const stateTabs = Array.from(document.querySelectorAll(".state-tab"));

  const osHomeLayer = document.getElementById("os-home-layer");
  const homeWaLaunch = document.getElementById("home-wa-launch");
  const homeVoiceChip = document.getElementById("home-voice-chip");
  const waSearchBar = document.getElementById("wa-search-bar");
  const waSearchTyped = document.getElementById("wa-search-typed");
  const waSearchIconBtn = document.querySelector('[data-target="wa-search"]');
  const waChatRows = Array.from(document.querySelectorAll("#wa-chat-list .wa-row"));
  const waAhmadRow = document.querySelector('[data-target="wa-ahmad"]');
  const waTreePill = document.getElementById("wa-tree-pill");
  const waThreadView = document.getElementById("wa-thread-view");
  const memAnswerCard = document.getElementById("mem-answer-card");
  const bankAppSurface = document.getElementById("bank-app-surface");
  const bankSendBtn = document.querySelector('[data-target="bank-send"]');
  const shieldScrim = document.getElementById("shield-scrim");
  const shieldSheet = document.getElementById("shield-sheet");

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

  function updateHudLabel(state, paused) {
    if (paused) {
      hudLabel.textContent = t("hud_stopped");
      if (hudMeta) hudMeta.textContent = "OFF";
      return;
    }
    const map = {
      listening: "hud_listening",
      acting: "hud_acting",
      memory: "hud_memory",
      shield: "hud_shield",
    };
    hudLabel.textContent = t(map[state] || "hud_listening");
    if (hudMeta) hudMeta.textContent = HUD_META[state] || "180ms";
  }

  function updateBeatUI(state, beat) {
    demoPhone.setAttribute("data-beat", String(beat));
    beatDots.forEach((dot) => {
      dot.setAttribute("data-active", Number(dot.getAttribute("data-dot")) <= beat ? "true" : "false");
    });
    const ratio = beat === 1 ? 0.33 : beat === 2 ? 0.67 : 1;
    stateTabs.forEach((tab) => {
      if (tab.getAttribute("data-state") === state) {
        tab.style.setProperty("--tab-progress", String(ratio));
      } else {
        tab.style.setProperty("--tab-progress", "0");
      }
    });
    if (demoStepLabel) {
      demoStepLabel.textContent = t(`step_${state}_${beat}`);
    }
  }

  function syncDemoPlayToggle() {
    demoPlayToggle.setAttribute("aria-pressed", demoAutoPaused ? "true" : "false");
    demoPlayIcon.setAttribute("href", demoAutoPaused ? "#ic-play" : "#ic-pause");
    demoPlayLabel.textContent = demoAutoPaused ? t("demo_play") : t("demo_pause");
    demoReplayBtn.setAttribute("aria-label", t("demo_replay_aria"));
  }

  /* Monotonic cancellable scheduler for choreographed beats */
  function cancelDemoTimers() {
    demoRunToken += 1;
    demoTimers.forEach((id) => clearTimeout(id));
    demoTimers = [];
    document.querySelectorAll("[data-pressed='true']").forEach((el) => el.removeAttribute("data-pressed"));
    demoCursor.removeAttribute("data-pressing");
  }

  function schedule(token, ms, fn) {
    const id = setTimeout(() => {
      if (token !== demoRunToken) return;
      fn();
    }, ms);
    demoTimers.push(id);
  }

  /* Dynamic target measurement relative to .phone-screen */
  function getTargetCoords(selector, aimX = 0.62, aimY = 0.58) {
    const target = demoPhone.querySelector(selector);
    if (!target) return null;
    const phoneRect = demoPhone.getBoundingClientRect();
    const targetRect = target.getBoundingClientRect();
    if (phoneRect.width === 0 || targetRect.width === 0) return null;
    return {
      el: target,
      x: targetRect.left - phoneRect.left + targetRect.width * aimX,
      y: targetRect.top - phoneRect.top + targetRect.height * aimY,
    };
  }

  function parkCursor(x = 155, y = 260, visible = false) {
    demoCursor.setAttribute("data-visible", visible ? "true" : "false");
    demoCursor.style.transform = `translate3d(${Math.round(x)}px, ${Math.round(y)}px, 0) scale(1)`;
  }

  function moveCursorTo(selector, aimX = 0.62, aimY = 0.58) {
    const coords = getTargetCoords(selector, aimX, aimY);
    if (!coords) return null;
    demoCursor.setAttribute("data-visible", "true");
    demoCursor.style.transform = `translate3d(${Math.round(coords.x)}px, ${Math.round(coords.y)}px, 0) scale(1)`;
    return coords;
  }

  function fireRippleAt(x, y) {
    demoRipple.style.setProperty("--rx", `${Math.round(x)}px`);
    demoRipple.style.setProperty("--ry", `${Math.round(y)}px`);
    demoRipple.removeAttribute("data-fire");
    void demoRipple.offsetWidth;
    demoRipple.setAttribute("data-fire", "true");
  }

  function tapTarget(token, selector, aimX = 0.62, aimY = 0.58, onTap) {
    const coords = moveCursorTo(selector, aimX, aimY);
    if (!coords) {
      if (onTap) onTap();
      return;
    }
    schedule(token, 520, () => {
      demoCursor.setAttribute("data-pressing", "true");
      demoCursor.style.transform = `translate3d(${Math.round(coords.x)}px, ${Math.round(coords.y)}px, 0) scale(0.84)`;
      coords.el.setAttribute("data-pressed", "true");
      fireRippleAt(coords.x, coords.y);
      schedule(token, 170, () => {
        coords.el.removeAttribute("data-pressed");
        demoCursor.removeAttribute("data-pressing");
        demoCursor.style.transform = `translate3d(${Math.round(coords.x)}px, ${Math.round(coords.y)}px, 0) scale(1)`;
        if (onTap) onTap();
      });
    });
  }

  function resetSceneSubstates(state) {
    demoRipple.removeAttribute("data-fire");
    if (state === "listening") {
      if (osHomeLayer) osHomeLayer.setAttribute("data-hidden", "false");
      homeWaLaunch.setAttribute("data-open", "false");
      homeVoiceChip.textContent = 'open_app("WhatsApp")';
    } else if (state === "acting") {
      waSearchBar.setAttribute("data-open", "false");
      waSearchTyped.textContent = "";
      if (waSearchIconBtn) waSearchIconBtn.removeAttribute("data-active");
      waChatRows.forEach((row) => {
        row.removeAttribute("data-dimmed");
        row.removeAttribute("data-highlight");
      });
      waThreadView.setAttribute("data-open", "false");
      waTreePill.textContent = '#4 · find_and_tap("Search")';
    } else if (state === "memory") {
      memAnswerCard.setAttribute("data-open", "false");
    } else if (state === "shield") {
      bankAppSurface.setAttribute("data-dimmed", "false");
      if (bankSendBtn) bankSendBtn.removeAttribute("data-intercepted");
      shieldScrim.setAttribute("data-open", "false");
      shieldSheet.setAttribute("data-open", "false");
    }
  }

  /* Clear, complete poster frame for reduced motion or paused view */
  function applyPosterFrame(state) {
    resetSceneSubstates(state);
    parkCursor(0, 0, false);
    if (state === "listening") {
      if (osHomeLayer) osHomeLayer.setAttribute("data-hidden", "true");
      homeWaLaunch.setAttribute("data-open", "true");
      updateBeatUI("listening", 3);
    } else if (state === "acting") {
      waSearchBar.setAttribute("data-open", "true");
      waSearchTyped.textContent = currentLang === "ar" ? "أحمد" : "Ahmad";
      waThreadView.setAttribute("data-open", "true");
      updateBeatUI("acting", 3);
    } else if (state === "memory") {
      memAnswerCard.setAttribute("data-open", "true");
      updateBeatUI("memory", 3);
    } else if (state === "shield") {
      bankAppSurface.setAttribute("data-dimmed", "true");
      if (bankSendBtn) bankSendBtn.setAttribute("data-intercepted", "true");
      shieldScrim.setAttribute("data-open", "true");
      shieldSheet.setAttribute("data-open", "true");
      updateBeatUI("shield", 3);
    }
  }

  function runDemoSequence(state) {
    cancelDemoTimers();
    const token = demoRunToken;

    if (demoAutoPaused || reducedMotionQuery.matches || !demoInView || demoPhone.getAttribute("data-paused") === "true") {
      applyPosterFrame(state);
      return;
    }

    resetSceneSubstates(state);
    updateBeatUI(state, 1);
    parkCursor(150, 290, false);

    if (state === "listening") {
      schedule(token, 950, () => {
        updateBeatUI("listening", 2);
        homeVoiceChip.textContent = 'open_app("WhatsApp") · 180ms';
        tapTarget(token, '[data-target="app-whatsapp"]', 0.56, 0.5, () => {
          schedule(token, 260, () => {
            homeWaLaunch.setAttribute("data-open", "true");
            schedule(token, 290, () => {
              if (osHomeLayer) osHomeLayer.setAttribute("data-hidden", "true");
            });
            parkCursor(150, 340, false);
            updateBeatUI("listening", 3);
            schedule(token, 2400, () => runDemoSequence("listening"));
          });
        });
      });
    } else if (state === "acting") {
      schedule(token, 550, () => {
        tapTarget(token, '[data-target="wa-search"]', 0.5, 0.5, () => {
          if (waSearchIconBtn) waSearchIconBtn.setAttribute("data-active", "true");
          waSearchBar.setAttribute("data-open", "true");
          updateBeatUI("acting", 2);
          const word = currentLang === "ar" ? "أحمد" : "Ahmad";
          let idx = 0;
          const typeNext = () => {
            if (token !== demoRunToken) return;
            idx += 1;
            waSearchTyped.textContent = word.slice(0, idx);
            if (idx < word.length) {
              schedule(token, 95, typeNext);
            } else {
              waTreePill.textContent = 'search_in_app("Ahmad") · +180ms';
              waChatRows.forEach((row) => {
                if (row.getAttribute("data-contact") !== "ahmad") {
                  row.setAttribute("data-dimmed", "true");
                } else {
                  row.setAttribute("data-highlight", "true");
                }
              });
              schedule(token, 380, () => {
                tapTarget(token, '[data-target="wa-ahmad"]', 0.64, 0.52, () => {
                  schedule(token, 220, () => {
                    waThreadView.setAttribute("data-open", "true");
                    parkCursor(150, 360, false);
                    updateBeatUI("acting", 3);
                    schedule(token, 2500, () => runDemoSequence("acting"));
                  });
                });
              });
            }
          };
          schedule(token, 220, typeNext);
        });
      });
    } else if (state === "memory") {
      schedule(token, 900, () => {
        updateBeatUI("memory", 2);
        tapTarget(token, '[data-target="yt-search"]', 0.5, 0.5, () => {
          schedule(token, 280, () => {
            memAnswerCard.setAttribute("data-open", "true");
            parkCursor(150, 340, false);
            updateBeatUI("memory", 3);
            schedule(token, 2500, () => runDemoSequence("memory"));
          });
        });
      });
    } else if (state === "shield") {
      schedule(token, 850, () => {
        moveCursorTo('[data-target="bank-send"]', 0.68, 0.5);
        schedule(token, 680, () => {
          updateBeatUI("shield", 2);
          if (bankSendBtn) bankSendBtn.setAttribute("data-intercepted", "true");
          const coords = getTargetCoords('[data-target="bank-send"]', 0.5, 0.5);
          if (coords) fireRippleAt(coords.x, coords.y);
          bankAppSurface.setAttribute("data-dimmed", "true");
          shieldScrim.setAttribute("data-open", "true");
          shieldSheet.setAttribute("data-open", "true");
          parkCursor(150, 290, false);
          schedule(token, 480, () => {
            updateBeatUI("shield", 3);
            schedule(token, 2800, () => runDemoSequence("shield"));
          });
        });
      });
    }
  }

  function applyLang(lang, persist = true) {
    currentLang = lang === "ar" ? "ar" : "en";
    htmlEl.lang = currentLang;
    htmlEl.dir = currentLang === "ar" ? "rtl" : "ltr";
    document.title = t("page_title");

    document.querySelectorAll("[data-i18n]").forEach((el) => {
      const key = el.getAttribute("data-i18n");
      const val = t(key);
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
    updateHudLabel(activeDemoState, demoPhone.getAttribute("data-paused") === "true");

    const currentBeat = Number(demoPhone.getAttribute("data-beat")) || 1;
    updateBeatUI(activeDemoState, currentBeat);

    const activeShot = document.querySelector('.shot-tab[aria-selected="true"]');
    if (activeShot && galleryImg) {
      galleryImg.alt = t(activeShot.getAttribute("data-alt-key"));
    }

    if (persist) {
      try {
        localStorage.setItem("airpilot_lang", currentLang);
      } catch (_) {}
      const url = new URL(window.location.href);
      url.searchParams.set("lang", currentLang);
      history.replaceState(null, "", url.toString());
    }

    runDemoSequence(activeDemoState);
    if (window.ScrollTrigger) {
      requestAnimationFrame(() => window.ScrollTrigger.refresh());
    }
  }

  function setDemoState(state, syncUrl = true) {
    activeDemoState = state;
    demoPhone.setAttribute("data-active-state", state);
    demoPhone.setAttribute("data-paused", "false");
    hudStopFeedback.textContent = "";
    simShieldFeedback.textContent = "";
    updateHudLabel(state, false);

    stateTabs.forEach((tab) => {
      tab.setAttribute("aria-selected", tab.getAttribute("data-state") === state ? "true" : "false");
    });

    document.querySelectorAll(".phone-scene").forEach((scene) => {
      scene.setAttribute("data-visible", scene.id === `scene-${state}` ? "true" : "false");
    });

    if (syncUrl) {
      const url = new URL(window.location.href);
      url.searchParams.set("state", state);
      history.replaceState(null, "", url.toString());
    }

    runDemoSequence(state);
  }

  /* Language Toggle (Hero nav + Scrolled sticky bar) */
  langToggleBtns.forEach((btn) => {
    btn.addEventListener("click", () => {
      applyLang(currentLang === "en" ? "ar" : "en");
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

  /* Interactive 4-State Demo Tabs (click + arrow keys) */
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

  /* Playback Controls */
  demoReplayBtn.addEventListener("click", () => {
    demoAutoPaused = false;
    demoPhone.setAttribute("data-paused", "false");
    hudStopFeedback.textContent = "";
    simShieldFeedback.textContent = "";
    updateHudLabel(activeDemoState, false);
    syncDemoPlayToggle();
    runDemoSequence(activeDemoState);
  });

  demoPlayToggle.addEventListener("click", () => {
    demoAutoPaused = !demoAutoPaused;
    syncDemoPlayToggle();
    runDemoSequence(activeDemoState);
  });

  /* Interactive Stop button inside Floating HUD pill */
  hudStopBtn.addEventListener("click", () => {
    const paused = demoPhone.getAttribute("data-paused") === "true";
    const nextPaused = !paused;
    demoPhone.setAttribute("data-paused", nextPaused ? "true" : "false");
    updateHudLabel(activeDemoState, nextPaused);
    hudStopFeedback.textContent = nextPaused ? t("stop_demo_msg") : "";
    if (nextPaused) {
      cancelDemoTimers();
    } else {
      runDemoSequence(activeDemoState);
    }
  });

  /* Interactive Safety Shield buttons (hold loop so user reads result) */
  document.getElementById("sim-cancel-btn").addEventListener("click", () => {
    demoAutoPaused = true;
    syncDemoPlayToggle();
    cancelDemoTimers();
    simShieldFeedback.textContent = t("sim_cancelled_msg");
  });
  document.getElementById("sim-confirm-btn").addEventListener("click", () => {
    demoAutoPaused = true;
    syncDemoPlayToggle();
    cancelDemoTimers();
    simShieldFeedback.textContent = t("sim_confirmed_msg");
  });

  /* Pause demo choreography when scrolled out of view */
  if ("IntersectionObserver" in window && demoSection) {
    const observer = new IntersectionObserver(
      (entries) => {
        entries.forEach((entry) => {
          const nextInView = entry.isIntersecting;
          if (nextInView !== demoInView) {
            demoInView = nextInView;
            if (demoInView) runDemoSequence(activeDemoState);
            else cancelDemoTimers();
          }
        });
      },
      { threshold: 0.12 },
    );
    observer.observe(demoSection);
  }

  /* Screenshot Gallery Tabs + idle preload */
  const shotTabs = Array.from(document.querySelectorAll(".shot-tab"));
  const preloadGallery = () => {
    shotTabs.forEach((tab) => {
      const src = tab.getAttribute("data-src");
      if (!src) return;
      const img = new Image();
      img.src = src;
    });
  };
  if ("requestIdleCallback" in window) {
    requestIdleCallback(preloadGallery, { timeout: 2500 });
  } else {
    setTimeout(preloadGallery, 1200);
  }
  let swapTimer = null;
  shotTabs.forEach((tab) => {
    tab.addEventListener("click", () => {
      shotTabs.forEach((b) => b.setAttribute("aria-selected", b === tab ? "true" : "false"));
      const src = tab.getAttribute("data-src");
      const altKey = tab.getAttribute("data-alt-key");
      if (galleryImg.getAttribute("src") === src) return;
      clearTimeout(swapTimer);
      galleryImg.setAttribute("data-swapping", "true");
      swapTimer = setTimeout(() => {
        galleryImg.src = src;
        galleryImg.alt = t(altKey);
        galleryImg.setAttribute("data-swapping", "false");
      }, 95);
    });
  });

  /* ADB OS Tabs */
  const osTabs = Array.from(document.querySelectorAll(".os-tab"));
  osTabs.forEach((tab) => {
    tab.addEventListener("click", () => {
      const os = tab.getAttribute("data-os");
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
    demoAutoPaused = e.matches;
    syncOrbToggleUi();
    syncDemoPlayToggle();
    runDemoSequence(activeDemoState);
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
        const targets = section.querySelectorAll(".section-head, .editorial-row, .demo-stage-plinth, .screens-plinth, .table-wrap, .install-grid, .faq-grid");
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

  /* Initial state from URL / localStorage */
  const params = new URLSearchParams(window.location.search);
  let startLang = params.get("lang");
  if (!startLang) {
    try {
      startLang = localStorage.getItem("airpilot_lang");
    } catch (_) {}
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
