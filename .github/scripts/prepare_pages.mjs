/* SPDX-License-Identifier: Apache-2.0
   Copyright 2026 Peter Adel / AirPilot Contributors
   https://github.com/0PeterAdel/airpilot */

import fs from "node:fs";
import path from "node:path";
import vm from "node:vm";

const SITE_BASE = "https://0peteradel.github.io/airpilot";
const ANALYTICS_PLACEHOLDER = "<!-- __AIRPILOT_ANALYTICS__ -->";
const GSC_PLACEHOLDER = "<!-- __AIRPILOT_GSC__ -->";

const UUID_RE = /^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$/;
const HTTPS_URL_RE = /^https:\/\/[A-Za-z0-9._:/-]+$/;
const GSC_TOKEN_RE = /^[A-Za-z0-9_-]{10,128}$/;

function parseArgs(argv) {
  let dir = "website";
  for (let i = 0; i < argv.length; i++) {
    if (argv[i] === "--dir" && argv[i + 1]) {
      dir = argv[i + 1];
      i++;
    } else if (argv[i].startsWith("--dir=")) {
      dir = argv[i].slice("--dir=".length);
    }
  }
  return { dir };
}

function escapeHtmlAttr(value) {
  return String(value)
    .replaceAll("&", "&amp;")
    .replaceAll('"', "&quot;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;");
}

function escapeHtmlText(value) {
  return String(value)
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;");
}

function stripTags(html) {
  return String(html)
    .replace(/<[^>]+>/g, "")
    .replaceAll("&amp;", "&")
    .replaceAll("&lt;", "<")
    .replaceAll("&gt;", ">")
    .replaceAll("&quot;", '"')
    .replace(/\s+/g, " ")
    .trim();
}

function extractI18nObject(appJsSource) {
  const marker = "const I18N = ";
  const startIdx = appJsSource.indexOf(marker);
  if (startIdx === -1) {
    throw new Error("Could not find 'const I18N = ' in app.js");
  }
  const objStart = appJsSource.indexOf("{", startIdx + marker.length);
  if (objStart === -1) {
    throw new Error("Could not find opening '{' for I18N object in app.js");
  }

  let depth = 0;
  let inSingle = false;
  let inDouble = false;
  let inTemplate = false;
  let inLineComment = false;
  let inBlockComment = false;
  let escaped = false;
  let objEnd = -1;

  for (let i = objStart; i < appJsSource.length; i++) {
    const ch = appJsSource[i];
    const next = appJsSource[i + 1];

    if (inLineComment) {
      if (ch === "\n") inLineComment = false;
      continue;
    }
    if (inBlockComment) {
      if (ch === "*" && next === "/") {
        inBlockComment = false;
        i++;
      }
      continue;
    }
    if (inSingle) {
      if (escaped) escaped = false;
      else if (ch === "\\") escaped = true;
      else if (ch === "'") inSingle = false;
      continue;
    }
    if (inDouble) {
      if (escaped) escaped = false;
      else if (ch === "\\") escaped = true;
      else if (ch === '"') inDouble = false;
      continue;
    }
    if (inTemplate) {
      if (escaped) escaped = false;
      else if (ch === "\\") escaped = true;
      else if (ch === "`") inTemplate = false;
      continue;
    }

    if (ch === "/" && next === "/") {
      inLineComment = true;
      i++;
      continue;
    }
    if (ch === "/" && next === "*") {
      inBlockComment = true;
      i++;
      continue;
    }
    if (ch === "'") {
      inSingle = true;
      continue;
    }
    if (ch === '"') {
      inDouble = true;
      continue;
    }
    if (ch === "`") {
      inTemplate = true;
      continue;
    }

    if (ch === "{") depth++;
    else if (ch === "}") {
      depth--;
      if (depth === 0) {
        objEnd = i;
        break;
      }
    }
  }

  if (objEnd === -1) {
    throw new Error("Unbalanced braces while extracting I18N object from app.js");
  }

  const literal = appJsSource.slice(objStart, objEnd + 1);
  const parsed = vm.runInNewContext(`(${literal})`, Object.create(null), { timeout: 1000 });
  if (!parsed || typeof parsed !== "object" || !parsed.ar || !parsed.en) {
    throw new Error("Extracted I18N object is missing 'en' or 'ar' sections");
  }

  const requiredArKeys = ["page_title", "hero_title"];
  for (let n = 1; n <= 6; n++) {
    requiredArKeys.push(`faq_${n}_q`, `faq_${n}_a`);
  }
  for (const key of requiredArKeys) {
    if (typeof parsed.ar[key] !== "string" || !parsed.ar[key].trim()) {
      throw new Error(`Missing or empty required Arabic translation key: ${key}`);
    }
  }

  return parsed;
}

function replaceMetaAttr(html, attrName, attrVal, content) {
  const escaped = attrVal.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  const rx = new RegExp(`(<meta\\s+${attrName}="${escaped}"\\s+content=")[^"]*("\\s*>)`, "i");
  if (!rx.test(html)) {
    throw new Error(`Could not find meta tag ${attrName}="${attrVal}"`);
  }
  return html.replace(rx, `$1${escapeHtmlAttr(content)}$2`);
}

function cleanChapterName(title) {
  return String(title).replace(/^\d+:\d+\s*·\s*/, "").trim();
}

function buildArabicJsonLd(ar) {
  const faqEntities = [];
  for (let n = 1; n <= 6; n++) {
    faqEntities.push({
      "@type": "Question",
      name: stripTags(ar[`faq_${n}_q`]),
      acceptedAnswer: {
        "@type": "Answer",
        text: stripTags(ar[`faq_${n}_a`]),
      },
    });
  }

  const arDesc =
    "تحكّم في هاتفك الأندرويد بالصوت بدون لمس الشاشة. AirPilot مساعد ذكي مجاني ومفتوح المصدر يعمل بمفاتيحك من Gemini Live أو OpenRouter أو Groq أو Ollama. حجم APK 12.5 ميجابايت.";

  const graph = {
    "@context": "https://schema.org",
    "@graph": [
      {
        "@type": "WebSite",
        "@id": `${SITE_BASE}/ar/#website`,
        name: "AirPilot",
        url: `${SITE_BASE}/ar/`,
        inLanguage: ["ar", "en"],
      },
      {
        "@type": ["SoftwareApplication", "MobileApplication"],
        "@id": `${SITE_BASE}/ar/#app`,
        name: "AirPilot",
        alternateName: ["تطبيق AirPilot", "اير بايلوت", "AirPilot Android", "AirPilot AI Agent"],
        description: arDesc,
        applicationCategory: "UtilitiesApplication",
        applicationSubCategory: "Voice Assistant",
        operatingSystem: "Android 11, Android 12, Android 13, Android 14, Android 15, Android 16",
        softwareVersion: "1.5.0",
        fileSize: "12.5MB",
        url: `${SITE_BASE}/ar/`,
        downloadUrl: "https://github.com/0PeterAdel/airpilot/releases/latest/download/AirPilot.apk",
        installUrl: `${SITE_BASE}/ar/#install`,
        releaseNotes: "https://github.com/0PeterAdel/airpilot/releases/tag/v1.5.0",
        license: "https://www.apache.org/licenses/LICENSE-2.0",
        isAccessibleForFree: true,
        offers: {
          "@type": "Offer",
          price: "0",
          priceCurrency: "USD",
          availability: "https://schema.org/InStock",
        },
        author: {
          "@type": "Person",
          name: "Peter Adel",
          url: "https://github.com/0PeterAdel",
        },
        codeRepository: "https://github.com/0PeterAdel/airpilot",
        sameAs: [
          "https://github.com/0PeterAdel/airpilot",
          "https://airpilot.en.uptodown.com/android",
        ],
        inLanguage: ["ar", "en"],
        image: `${SITE_BASE}/assets/og-image-ar.png`,
        screenshot: [
          `${SITE_BASE}/assets/screen-welcome.webp`,
          `${SITE_BASE}/assets/screen-providers.webp`,
          `${SITE_BASE}/assets/screen-openrouter.webp`,
          `${SITE_BASE}/assets/screen-live-models.webp`,
          `${SITE_BASE}/assets/screen-access.webp`,
        ],
        featureList: [
          "تحكّم صوتي وبصري كامل في تطبيقات أندرويد بدون لمس الشاشة",
          "استخدام مفاتيحك المجانية من Gemini Live أو OpenRouter أو Groq أو Ollama المحلي",
          "كلمة تنبيه أوفلاين عبر ONNX وبصمة صوتية محلية",
          "ذاكرة SQLite محلية على الجهاز مع أدلة للتطبيقات",
          "واجهة عربية كاملة RTL واختصارات صوتية عربية",
          "تشفير المفاتيح عبر AES-256-GCM وحجب تطبيقات البنوك وكلمات المرور",
        ],
      },
      {
        "@type": "FAQPage",
        "@id": `${SITE_BASE}/ar/#faq`,
        mainEntity: faqEntities,
      },
      {
        "@type": "VideoObject",
        "@id": `${SITE_BASE}/ar/#demo-video`,
        name: "عرض عملي لـ AirPilot v1.5.0 على أندرويد 15",
        description: stripTags(ar.demo_sub),
        thumbnailUrl: `${SITE_BASE}/assets/airpilot-demo-poster.webp`,
        contentUrl: `${SITE_BASE}/assets/airpilot-demo.mp4`,
        uploadDate: "2026-12-26T20:18:00Z",
        duration: "PT2M56S",
        inLanguage: "ar",
        hasPart: [
          {
            "@type": "Clip",
            name: cleanChapterName(ar.state_listening_title),
            startOffset: 0,
            endOffset: 21,
            url: `${SITE_BASE}/ar/?state=listening#demo`,
          },
          {
            "@type": "Clip",
            name: cleanChapterName(ar.state_acting_title),
            startOffset: 21,
            endOffset: 91,
            url: `${SITE_BASE}/ar/?state=acting#demo`,
          },
          {
            "@type": "Clip",
            name: cleanChapterName(ar.state_memory_title),
            startOffset: 91,
            endOffset: 131,
            url: `${SITE_BASE}/ar/?state=memory#demo`,
          },
          {
            "@type": "Clip",
            name: cleanChapterName(ar.state_shield_title),
            startOffset: 131,
            endOffset: 176,
            url: `${SITE_BASE}/ar/?state=shield#demo`,
          },
        ],
      },
    ],
  };

  return JSON.stringify(graph, null, 2)
    .split("\n")
    .map((line) => `  ${line}`)
    .join("\n");
}

function buildArabicPage(enHtml, i18n) {
  const ar = i18n.ar;
  const en = i18n.en;
  const arTitle = ar.page_title;
  const arDesc =
    "تحكّم في هاتفك الأندرويد بالصوت بدون لمس الشاشة. AirPilot مساعد ذكي مجاني ومفتوح المصدر يعمل بمفاتيحك من Gemini Live أو OpenRouter أو Groq أو Ollama. حجم APK 12.5 ميجابايت.";
  const arOgDesc =
    "مساعد صوتي وبصري مجاني لأندرويد يعمل بمفاتيحك من Gemini Live أو OpenRouter أو Groq أو Ollama بدون خادم وسيط. حجم APK 12.5 ميجابايت ورخصة Apache 2.0.";
  const arImageAlt =
    "واجهة AirPilot مساعد أندرويد الصوتي والبصري المفتوح المصدر على أندرويد 15";

  let html = enHtml;

  // Root language and direction
  if (!html.includes('<html lang="en" dir="ltr">')) {
    throw new Error('Could not find <html lang="en" dir="ltr"> in index.html');
  }
  html = html.replace('<html lang="en" dir="ltr">', '<html lang="ar" dir="rtl">');

  // Title, description, canonical
  html = html.replace(/<title>[^<]*<\/title>/i, `<title>${escapeHtmlText(arTitle)}</title>`);
  html = replaceMetaAttr(html, "name", "description", arDesc);
  if (!html.includes(`<link rel="canonical" href="${SITE_BASE}/">`)) {
    throw new Error("Could not find English canonical link in index.html");
  }
  html = html.replace(
    `<link rel="canonical" href="${SITE_BASE}/">`,
    `<link rel="canonical" href="${SITE_BASE}/ar/">`,
  );

  // Open Graph & Twitter tags
  html = replaceMetaAttr(html, "property", "og:locale", "ar_AR");
  html = replaceMetaAttr(html, "property", "og:locale:alternate", "en_US");
  html = replaceMetaAttr(html, "property", "og:url", `${SITE_BASE}/ar/`);
  html = replaceMetaAttr(html, "property", "og:title", arTitle);
  html = replaceMetaAttr(html, "property", "og:description", arOgDesc);
  html = replaceMetaAttr(html, "property", "og:image", `${SITE_BASE}/assets/og-image-ar.png`);
  html = replaceMetaAttr(html, "property", "og:image:alt", arImageAlt);
  html = replaceMetaAttr(html, "name", "twitter:title", arTitle);
  html = replaceMetaAttr(html, "name", "twitter:description", arDesc);
  html = replaceMetaAttr(html, "name", "twitter:image", `${SITE_BASE}/assets/og-image-ar.png`);
  html = replaceMetaAttr(html, "name", "twitter:image:alt", arImageAlt);

  // Localized Arabic JSON-LD
  const ldRx = /(<script type="application\/ld\+json">)[\s\S]*?(<\/script>)/i;
  if (!ldRx.test(html)) {
    throw new Error("Could not find JSON-LD script block in index.html");
  }
  html = html.replace(ldRx, `$1\n${buildArabicJsonLd(ar)}\n  $2`);

  // Pre-render all data-i18n elements with Arabic copy
  const totalI18nTags = (html.match(/\bdata-i18n="[^"]+"/g) || []).length;
  let replacedCount = 0;
  const i18nElRx = /(<([a-zA-Z0-9]+)\b[^>]*\bdata-i18n="([^"]+)"[^>]*>)([\s\S]*?)(<\/\2>)/g;
  html = html.replace(i18nElRx, (full, openTag, tag, key, _inner, closeTag) => {
    const val = ar[key] ?? en[key];
    if (val == null) {
      throw new Error(`Missing translation for data-i18n="${key}"`);
    }
    replacedCount++;
    const rendered = val.includes("<") ? val : escapeHtmlText(val);
    return `${openTag}${rendered}${closeTag}`;
  });
  if (replacedCount !== totalI18nTags) {
    throw new Error(`data-i18n replacement mismatch: replaced ${replacedCount} of ${totalI18nTags}`);
  }

  // Update data-alt-key image alt attributes
  let altCount = 0;
  const imgTagRx = /<img\b[^>]*\bdata-alt-key="([^"]+)"[^>]*>/g;
  html = html.replace(imgTagRx, (tagHtml, altKey) => {
    const altVal = ar[altKey] ?? en[altKey];
    if (altVal == null) {
      throw new Error(`Missing translation for data-alt-key="${altKey}"`);
    }
    if (!/\balt="[^"]*"/.test(tagHtml)) {
      throw new Error(`Image with data-alt-key="${altKey}" lacks alt attribute`);
    }
    altCount++;
    return tagHtml.replace(/\balt="[^"]*"/, `alt="${escapeHtmlAttr(altVal)}"`);
  });

  // Update both language switcher buttons to offer English
  const langBtnRx = /(<button\b[^>]*\bdata-lang-switch\b[^>]*>)العربية(<\/button>)/g;
  let langBtnCount = 0;
  html = html.replace(langBtnRx, (_full, openTag, closeTag) => {
    langBtnCount++;
    const updatedOpen = openTag.replace(
      'aria-label="Switch language to Arabic"',
      'aria-label="Switch language to English"',
    );
    return `${updatedOpen}English${closeTag}`;
  });
  if (langBtnCount !== 2) {
    throw new Error(`Expected 2 language switch buttons, updated ${langBtnCount}`);
  }

  // Rewrite relative asset/CSS/JS/manifest/privacy paths cleanly (never use <base href>)
  html = html
    .replaceAll('href="assets/', 'href="../assets/')
    .replaceAll('src="assets/', 'src="../assets/')
    .replaceAll('poster="assets/', 'poster="../assets/')
    .replaceAll('href="tokens.css', 'href="../tokens.css')
    .replaceAll('href="styles.css', 'href="../styles.css')
    .replaceAll('src="app.js', 'src="../app.js')
    .replaceAll('href="site.webmanifest', 'href="../site.webmanifest')
    .replaceAll('href="./privacy.html"', 'href="../privacy.html"');

  console.log(`Generated Arabic page copy: ${replacedCount} i18n nodes, ${altCount} image alts, ${langBtnCount} lang buttons.`);
  return html;
}

function buildSnippetsFromEnv() {
  const websiteId = (process.env.UMAMI_WEBSITE_ID || "").trim();
  const scriptUrl = (process.env.UMAMI_SCRIPT_URL || "").trim() || "https://cloud.umami.is/script.js";
  const gscToken = (process.env.GOOGLE_SITE_VERIFICATION || "").trim();

  let analyticsSnippet = "";
  if (!websiteId) {
    console.log("UMAMI_WEBSITE_ID is not set; stripping analytics placeholder.");
  } else {
    if (!UUID_RE.test(websiteId)) {
      throw new Error(`UMAMI_WEBSITE_ID must be a valid UUID. Got: ${JSON.stringify(websiteId)}`);
    }
    if (!HTTPS_URL_RE.test(scriptUrl)) {
      throw new Error(`UMAMI_SCRIPT_URL must be a valid HTTPS URL. Got: ${JSON.stringify(scriptUrl)}`);
    }
    analyticsSnippet = `<script defer src="${scriptUrl}" data-website-id="${websiteId}" data-domains="0peteradel.github.io"></script>`;
    console.log(`Injecting Umami analytics script from ${scriptUrl}.`);
  }

  let gscSnippet = "";
  if (!gscToken) {
    console.log("GOOGLE_SITE_VERIFICATION is not set; stripping GSC placeholder.");
  } else {
    if (!GSC_TOKEN_RE.test(gscToken)) {
      throw new Error("GOOGLE_SITE_VERIFICATION failed format validation.");
    }
    gscSnippet = `<meta name="google-site-verification" content="${gscToken}">`;
    console.log("Injecting Google Search Console verification meta tag.");
  }

  return { analyticsSnippet, gscSnippet };
}

function injectPlaceholders(html, label, { analyticsSnippet, gscSnippet }) {
  if (!html.includes(ANALYTICS_PLACEHOLDER)) {
    throw new Error(`Missing ${ANALYTICS_PLACEHOLDER} in ${label}`);
  }
  if (!html.includes(GSC_PLACEHOLDER)) {
    throw new Error(`Missing ${GSC_PLACEHOLDER} in ${label}`);
  }
  return html
    .replace(ANALYTICS_PLACEHOLDER, analyticsSnippet)
    .replace(GSC_PLACEHOLDER, gscSnippet);
}

function validateGeneratedHtml(html, label, isArabic) {
  if (html.includes(ANALYTICS_PLACEHOLDER)) {
    throw new Error(`Leftover analytics placeholder in ${label}`);
  }
  if (html.includes(GSC_PLACEHOLDER)) {
    throw new Error(`Leftover GSC placeholder in ${label}`);
  }

  const ldMatch = html.match(/<script type="application\/ld\+json">([\s\S]*?)<\/script>/i);
  if (!ldMatch) {
    throw new Error(`Missing JSON-LD block in ${label}`);
  }
  const parsed = JSON.parse(ldMatch[1]);
  if (!parsed || !Array.isArray(parsed["@graph"]) || parsed["@graph"].length < 4) {
    throw new Error(`Invalid JSON-LD @graph in ${label}`);
  }

  if (isArabic) {
    if (!html.includes('<html lang="ar" dir="rtl">')) {
      throw new Error(`${label} missing <html lang="ar" dir="rtl">`);
    }
    if (!html.includes(`<link rel="canonical" href="${SITE_BASE}/ar/">`)) {
      throw new Error(`${label} canonical does not point to /airpilot/ar/`);
    }
    if (!html.includes(`${SITE_BASE}/assets/og-image-ar.png`)) {
      throw new Error(`${label} missing Arabic OG image URL`);
    }
    const badRelativePatterns = [
      'href="assets/',
      'src="assets/',
      'poster="assets/',
      'href="tokens.css',
      'href="styles.css',
      'src="app.js',
      'href="site.webmanifest',
      'href="./privacy.html"',
    ];
    for (const pat of badRelativePatterns) {
      if (html.includes(pat)) {
        throw new Error(`${label} contains un-rewritten relative path: ${pat}`);
      }
    }
  }
}

function main() {
  const { dir } = parseArgs(process.argv.slice(2));
  const siteDir = path.resolve(dir);
  const indexPath = path.join(siteDir, "index.html");
  const appJsPath = path.join(siteDir, "app.js");
  const arDir = path.join(siteDir, "ar");
  const arIndexPath = path.join(arDir, "index.html");

  const enSource = fs.readFileSync(indexPath, "utf8");
  const appJsSource = fs.readFileSync(appJsPath, "utf8");
  const i18n = extractI18nObject(appJsSource);
  const snippets = buildSnippetsFromEnv();

  const arSource = buildArabicPage(enSource, i18n);
  const enOut = injectPlaceholders(enSource, "index.html", snippets);
  const arOut = injectPlaceholders(arSource, "ar/index.html", snippets);

  validateGeneratedHtml(enOut, "index.html", false);
  validateGeneratedHtml(arOut, "ar/index.html", true);

  fs.writeFileSync(indexPath, enOut, "utf8");
  fs.mkdirSync(arDir, { recursive: true });
  fs.writeFileSync(arIndexPath, arOut, "utf8");

  console.log(`Processed ${indexPath} and ${arIndexPath} successfully.`);
}

main();
