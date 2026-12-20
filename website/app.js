/* ==========================================================================
   AirPilot Launch Website — Interactive Behavior
   Zero dependencies, interruptible transitions, EN/AR RTL, reduced motion.
   ========================================================================== */

(() => {
  "use strict";

  const HASH_V101 = "731dd594eb0f24f386843ffac499a1b29780c5645b26992c5ac351d996441d79";
  const ADB_COMMANDS = {
    unix: `curl -fL "https://github.com/0PeterAdel/airpilot/releases/download/v1.0.1/AirPilot.apk" -o ~/Downloads/AirPilot.apk && echo "${HASH_V101}  $HOME/Downloads/AirPilot.apk" | sha256sum -c - && adb install -r ~/Downloads/AirPilot.apk`,
    win: `curl.exe -fL "https://github.com/0PeterAdel/airpilot/releases/download/v1.0.1/AirPilot.apk" -o "$env:USERPROFILE\\Downloads\\AirPilot.apk"; if ($?) { adb install -r "$env:USERPROFILE\\Downloads\\AirPilot.apk" }`,
  };

  const I18N = {
    en: {
      page_title: "AirPilot — Open-source Android voice & vision agent",
      skip_link: "Skip to content",
      nav_demo: "Demo",
      nav_screens: "Screenshots",
      nav_compare: "Compare",
      nav_install: "Install",
      nav_faq: "FAQ",
      nav_download: "Download",
      lang_btn: "العربية",
      lang_btn_aria: "Switch language to Arabic",
      hero_title: "Speak to your phone. Keep your keys.",
      hero_lead:
        "AirPilot is an open-source Android voice and vision agent powered by your own free Gemini Live, OpenRouter, Groq, or local Ollama keys. No proxy server, no subscription, 700 KB total.",
      hero_cta_download: "Download APK (700 KB)",
      hero_cta_adb: "Install via ADB",
      spec_size: "0.7 MB APK",
      spec_live: "Free Gemini Live",
      spec_vt: "0/65 VirusTotal (v1.0.0)",
      spec_android: "Android 11–16",
      orb_caption: "Live voice & screen orb",
      orb_pause: "Pause",
      orb_play: "Play",
      demo_title: "Four states, one clear HUD.",
      demo_sub:
        "Switch states below to see how AirPilot listens, acts across apps, recalls local memory, and stops before risky taps.",
      demo_badge: "Interactive preview — scripted UI simulation",
      state_listening_title: "Listening",
      state_listening_desc:
        "Real-time Gemini Live voice with 5-band FFT bars and bilingual open_app shortcuts that skip home-screen swiping.",
      state_acting_title: "Acting",
      state_acting_desc:
        "Cyan glider cursor taps exact UI tree controls with +300 ms screen refresh and on-device Anti-Loop detection.",
      state_memory_title: "Memory Recall",
      state_memory_desc:
        "Private SQLite database stores preferences and learned app playbooks on your phone — zero cloud memory sync.",
      state_shield_title: "Banking Safety Shield",
      state_shield_desc:
        "Asks before Send, Delete, or Pay actions, and automatically excludes password fields, OTPs, and banking apps.",
      hud_listening: "Listening…",
      hud_acting: "Acting…",
      hud_memory: "Memory recalled",
      hud_shield: "Paused for approval",
      hud_stopped: "Stopped instantly",
      sim_voice_label: "Live voice request",
      sim_voice_quote: "“Open WhatsApp and search Ahmad”",
      sim_shortcut_wifi: "Direct shortcut",
      sim_shortcut_web: "Instant search",
      sim_act_label: "Accessibility UI tree",
      sim_el_1: "Chats",
      sim_el_4: "Search",
      sim_el_9: "Calls",
      sim_mem_quote: "Pinned: “Prefer Egyptian Arabic replies”",
      sim_mem_badge: "Local only · prompt-injection fenced",
      sim_mem_playbook_label: "Learned app playbook",
      sim_mem_playbook: "Use search bar instead of scrolling",
      sim_shield_label: "OnDeviceSafetyGate intercepted",
      sim_shield_quote: "Confirm “Send transfer” before AirPilot taps?",
      sim_shield_badge: "Passwords, OTPs & banks blocked",
      sim_cancel: "Cancel",
      sim_confirm: "Allow once",
      sim_cancelled_msg: "Blocked — action cancelled safely.",
      sim_confirmed_msg: "Demo only: user approved this single tap.",
      stop_demo_msg: "Session stopped immediately by user tap.",
      screens_title: "Captured on Android 15.",
      screens_sub:
        "Real screens from the OLED interface — full edge-to-edge insets, searchable dark bottom sheets, and zero white popups.",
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
      install_title: "Install and verify v1.0.1.",
      install_sub:
        "One signed universal APK for Android 11 through 16. Verify its SHA-256 checksum or install directly via ADB.",
      inst_apk_title: "Install directly on Android",
      inst_apk_desc: "Download the signed release binary (700 KB) directly from GitHub Releases.",
      inst_apk_btn: "Download AirPilot v1.0.1",
      copy_sha: "Copy SHA-256",
      copy_cmd: "Copy command",
      copied: "Copied",
      inst_step_1:
        "If Google Play Protect pauses a browser download, open <strong>Play Store → Profile → Play Protect → Settings</strong> and turn off scanning temporarily.",
      inst_step_2: "Install <strong>AirPilot.apk</strong>, then turn Play Protect right back on.",
      inst_step_3:
        "On Android 13–16: open <strong>App info → ⋮ → Allow restricted settings</strong>, then enable <strong>AirPilot Controls</strong> in Accessibility.",
      inst_release_link: "Release notes & SHA256SUMS",
      inst_vt_link: "VirusTotal 0/65 (v1.0.0)",
      inst_adb_title: "One-line ADB install (no Play Protect prompt)",
      inst_adb_desc: "Connect your phone with USB debugging enabled and run the command for your computer.",
      inst_providers_link: "Free provider setup guide",
      faq_title: "Good to know.",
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
      hero_title: "تحدّث لهاتفك. واحتفظ بمفاتيحك.",
      hero_lead:
        "AirPilot مساعد صوتي وبصري مفتوح المصدر لأندرويد يعمل بمفاتيحك المجانية من Gemini Live أو OpenRouter أو Groq أو Ollama المحلي — بدون خادم وسيط، بدون اشتراك، وبحجم 700 KB فقط.",
      hero_cta_download: "تحميل APK (700 KB)",
      hero_cta_adb: "التثبيت عبر ADB",
      spec_size: "حجم 0.7 MB",
      spec_live: "Gemini Live مجاني",
      spec_vt: "0/65 VirusTotal (v1.0.0)",
      spec_android: "أندرويد 11–16",
      orb_caption: "كرة الصوت والشاشة الحية",
      orb_pause: "إيقاف",
      orb_play: "تشغيل",
      demo_title: "أربع حالات، شريط تحكم واحد واضح.",
      demo_sub:
        "بدّل بين الحالات لترى كيف يستمع AirPilot وينفّذ داخل التطبيقات ويتذكّر تفضيلاتك محليًا ويتوقف قبل الخطوات الحساسة.",
      demo_badge: "معاينة تفاعلية — محاكاة للواجهة",
      state_listening_title: "الاستماع الحي",
      state_listening_desc:
        "صوت Gemini Live لحظي مع أشرطة FFT واختصارات open_app بالعربي والإنجليزي بدون التمرير عبر صفحات الشاشة.",
      state_acting_title: "التنفيذ الدقيق",
      state_acting_desc:
        "مؤشر سماوي ينقر على عناصر شجرة الواجهة بدقة مع تحديث فوري بعد 300 مللي ثانية وكاشف منع التكرار.",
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
      sim_voice_label: "أمر صوتي مباشر",
      sim_voice_quote: "«افتح واتساب وابحث عن أحمد»",
      sim_shortcut_wifi: "اختصار مباشر",
      sim_shortcut_web: "بحث فوري",
      sim_act_label: "شجرة عناصر الشاشة",
      sim_el_1: "الدردشات",
      sim_el_4: "بحث",
      sim_el_9: "المكالمات",
      sim_mem_quote: "مثبّت: «فضّل الردود باللهجة المصرية»",
      sim_mem_badge: "محلي فقط · محمي من حقن الأوامر",
      sim_mem_playbook_label: "خطة متعلَّمة للتطبيق",
      sim_mem_playbook: "استخدم شريط البحث بدل التمرير الطويل",
      sim_shield_label: "اعترضها OnDeviceSafetyGate",
      sim_shield_quote: "تأكيد الضغط على «إرسال التحويل»؟",
      sim_shield_badge: "حجب كلمات المرور وOTP والبنوك",
      sim_cancel: "إلغاء",
      sim_confirm: "سماح مرة",
      sim_cancelled_msg: "تم الحجب — أُلغي الإجراء بأمان.",
      sim_confirmed_msg: "معاينة فقط: تمت الموافقة على هذه النقرة.",
      stop_demo_msg: "توقفت الجلسة فورًا بلمسة المستخدم.",
      screens_title: "لقطات حقيقية على Android 15.",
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
      install_title: "التثبيت والتحقق من v1.0.1.",
      install_sub:
        "ملف APK واحد موقّع يدعم أندرويد 11 حتى 16 — تحقّق من بصمة SHA-256 أو ثبّته فورًا عبر ADB.",
      inst_apk_title: "التثبيت المباشر على أندرويد",
      inst_apk_desc: "حمّل النسخة الموقّعة (700 KB) مباشرة من صفحة GitHub Releases.",
      inst_apk_btn: "تحميل AirPilot v1.0.1",
      copy_sha: "نسخ SHA-256",
      copy_cmd: "نسخ الأمر",
      copied: "تم النسخ",
      inst_step_1:
        "إذا أوقف Google Play Protect التحميل من المتصفح: افتح <strong>متجر Play ← صورتك ← Play Protect ← الإعدادات</strong> وأوقف الفحص مؤقتًا.",
      inst_step_2: "ثبّت <strong>AirPilot.apk</strong> ثم أعد تشغيل Play Protect فورًا.",
      inst_step_3:
        "على أندرويد 13–16: افتح <strong>معلومات التطبيق ← ⋮ ← السماح بالإعدادات المقيّدة</strong>، ثم فعّل <strong>تحكم AirPilot</strong> في إمكانية الوصول.",
      inst_release_link: "ملاحظات الإصدار وSHA256SUMS",
      inst_vt_link: "VirusTotal 0/65 (v1.0.0)",
      inst_adb_title: "التثبيت بسطر واحد عبر ADB (بدون رسالة Play Protect)",
      inst_adb_desc: "وصّل الهاتف مع تفعيل USB debugging وشغّل الأمر المناسب لجهازك.",
      inst_providers_link: "دليل إعداد المزوّدين المجانيين",
      faq_title: "معلومات مهمة.",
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

  let currentLang = "en";
  let toastTimer = null;
  let activeDemoState = "listening";
  let orbPaused = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
  const reducedMotionQuery = window.matchMedia("(prefers-reduced-motion: reduce)");

  const htmlEl = document.documentElement;
  const langToggleBtn = document.getElementById("lang-toggle");
  const demoPhone = document.getElementById("demo-phone");
  const hudLabel = document.getElementById("hud-label");
  const hudStopBtn = document.getElementById("hud-stop-btn");
  const hudStopFeedback = document.getElementById("hud-stop-feedback");
  const simShieldFeedback = document.getElementById("sim-shield-feedback");
  const toastEl = document.getElementById("toast");
  const galleryImg = document.getElementById("gallery-img");
  const adbCmdEl = document.getElementById("adb-cmd");
  const orbToggleBtn = document.getElementById("orb-motion-toggle");
  const orbToggleIcon = document.getElementById("orb-toggle-icon");
  const orbToggleLabel = document.getElementById("orb-toggle-label");
  const orbCanvas = document.getElementById("orb-canvas");
  const orbTilt = document.getElementById("orb-tilt");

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

    langToggleBtn.textContent = t("lang_btn");
    langToggleBtn.setAttribute("aria-label", t("lang_btn_aria"));
    orbToggleLabel.textContent = orbPaused ? t("orb_play") : t("orb_pause");
    updateHudLabel(activeDemoState, demoPhone.getAttribute("data-paused") === "true");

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
  }

  function updateHudLabel(state, paused) {
    if (paused) {
      hudLabel.textContent = t("hud_stopped");
      return;
    }
    const map = {
      listening: "hud_listening",
      acting: "hud_acting",
      memory: "hud_memory",
      shield: "hud_shield",
    };
    hudLabel.textContent = t(map[state] || "hud_listening");
  }

  function setDemoState(state, syncUrl = true) {
    activeDemoState = state;
    demoPhone.setAttribute("data-active-state", state);
    demoPhone.setAttribute("data-paused", "false");
    hudStopFeedback.textContent = "";
    simShieldFeedback.textContent = "";
    updateHudLabel(state, false);

    document.querySelectorAll(".state-tab").forEach((tab) => {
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
  }

  /* Language Toggle */
  langToggleBtn.addEventListener("click", () => {
    applyLang(currentLang === "en" ? "ar" : "en");
  });

  /* Interactive 4-State Demo Tabs (click + arrow keys) */
  const stateTabs = Array.from(document.querySelectorAll(".state-tab"));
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

  /* Interactive Stop button inside Dynamic-Island HUD pill */
  hudStopBtn.addEventListener("click", () => {
    const paused = demoPhone.getAttribute("data-paused") === "true";
    const nextPaused = !paused;
    demoPhone.setAttribute("data-paused", nextPaused ? "true" : "false");
    updateHudLabel(activeDemoState, nextPaused);
    hudStopFeedback.textContent = nextPaused ? t("stop_demo_msg") : "";
  });

  /* Interactive Safety Shield buttons */
  document.getElementById("sim-cancel-btn").addEventListener("click", () => {
    simShieldFeedback.textContent = t("sim_cancelled_msg");
  });
  document.getElementById("sim-confirm-btn").addEventListener("click", () => {
    simShieldFeedback.textContent = t("sim_confirmed_msg");
  });

  /* Screenshot Gallery Tabs */
  const shotTabs = Array.from(document.querySelectorAll(".shot-tab"));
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

  /* Signature AirPilot Orb Canvas (Single GPU-light 2D luminous focal point) */
  let rafId = null;
  let orbPhase = 0;

  function drawOrb(phase) {
    if (!orbCanvas) return;
    const ctx = orbCanvas.getContext("2d");
    const dpr = Math.min(window.devicePixelRatio || 1, 2);
    const size = 420;
    if (orbCanvas.width !== size * dpr) {
      orbCanvas.width = size * dpr;
      orbCanvas.height = size * dpr;
    }
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, size, size);

    const cx = size / 2;
    const cy = size / 2;
    const pulse = 1 + Math.sin(phase * 1.6) * 0.028;
    const radius = 112 * pulse;

    // Soft outer ambient halo
    const halo = ctx.createRadialGradient(cx, cy, radius * 0.65, cx, cy, 198);
    halo.addColorStop(0, "rgba(34, 211, 238, 0.24)");
    halo.addColorStop(0.5, "rgba(59, 130, 246, 0.14)");
    halo.addColorStop(1, "rgba(0, 0, 0, 0)");
    ctx.fillStyle = halo;
    ctx.beginPath();
    ctx.arc(cx, cy, 198, 0, Math.PI * 2);
    ctx.fill();

    // Subtle orbital precision rings
    ctx.save();
    ctx.strokeStyle = "rgba(34, 211, 238, 0.24)";
    ctx.lineWidth = 1.5;
    ctx.beginPath();
    ctx.arc(cx, cy, 140, phase * 0.45, phase * 0.45 + Math.PI * 0.62);
    ctx.stroke();

    ctx.strokeStyle = "rgba(59, 130, 246, 0.22)";
    ctx.beginPath();
    ctx.arc(cx, cy, 156, -phase * 0.3 + 2.2, -phase * 0.3 + 3.4);
    ctx.stroke();
    ctx.restore();

    // Core sphere
    const shiftX = Math.cos(phase * 0.9) * 10;
    const shiftY = Math.sin(phase * 0.7) * 8;
    const grad = ctx.createRadialGradient(
      cx - 34 + shiftX,
      cy - 36 + shiftY,
      14,
      cx,
      cy,
      radius,
    );
    grad.addColorStop(0, "#67E8F9");
    grad.addColorStop(0.32, "#22D3EE");
    grad.addColorStop(0.68, "#3B82F6");
    grad.addColorStop(1, "#172554");

    ctx.beginPath();
    ctx.arc(cx, cy, radius, 0, Math.PI * 2);
    ctx.fillStyle = grad;
    ctx.fill();

    // Crisp inner rim light
    ctx.strokeStyle = "rgba(255, 255, 255, 0.34)";
    ctx.lineWidth = 1.2;
    ctx.stroke();

    // Signature AirPilot white glider mark
    ctx.save();
    ctx.translate(cx, cy + Math.sin(phase * 1.4) * 3.5);
    ctx.scale(2.35, 2.35);
    ctx.fillStyle = "#FFFFFF";
    ctx.beginPath();
    ctx.moveTo(-14, -12);
    ctx.lineTo(18, -1.5);
    ctx.lineTo(2.5, 4);
    ctx.lineTo(-2.8, 17.5);
    ctx.closePath();
    ctx.fill();
    ctx.restore();
  }

  function stepOrb() {
    if (orbPaused) {
      rafId = null;
      return;
    }
    orbPhase += 0.018;
    drawOrb(orbPhase);
    rafId = requestAnimationFrame(stepOrb);
  }

  function syncOrbToggleUi() {
    orbToggleBtn.setAttribute("aria-pressed", orbPaused ? "true" : "false");
    orbToggleIcon.setAttribute("href", orbPaused ? "#ic-play" : "#ic-pause");
    orbToggleLabel.textContent = orbPaused ? t("orb_play") : t("orb_pause");
    if (orbPaused) {
      if (rafId !== null) {
        cancelAnimationFrame(rafId);
        rafId = null;
      }
      drawOrb(orbPhase);
    } else if (rafId === null) {
      rafId = requestAnimationFrame(stepOrb);
    }
  }

  orbToggleBtn.addEventListener("click", () => {
    orbPaused = !orbPaused;
    syncOrbToggleUi();
  });

  reducedMotionQuery.addEventListener("change", (e) => {
    orbPaused = e.matches;
    syncOrbToggleUi();
  });

  /* Subtle pointer tilt on fine pointers only */
  if (window.matchMedia("(hover: hover) and (pointer: fine)").matches && orbTilt) {
    orbTilt.addEventListener("pointermove", (e) => {
      if (orbPaused) return;
      const r = orbTilt.getBoundingClientRect();
      const dx = (e.clientX - (r.left + r.width / 2)) / (r.width / 2);
      const dy = (e.clientY - (r.top + r.height / 2)) / (r.height / 2);
      orbTilt.style.transform = `translate3d(${dx * 6}px, ${dy * 6}px, 0)`;
    });
    orbTilt.addEventListener("pointerleave", () => {
      orbTilt.style.transform = "translate3d(0, 0, 0)";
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
  applyLang(startLang === "ar" ? "ar" : "en", false);

  const startState = params.get("state");
  if (startState && ["listening", "acting", "memory", "shield"].includes(startState)) {
    setDemoState(startState, false);
  }

  syncOrbToggleUi();
})();
