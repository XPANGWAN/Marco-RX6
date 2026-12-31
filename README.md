<!-- MARCO RX6 | Official project guide -->

<div align="center">

# MARCO RX6

### Your game library. Organized in one place.

**استكشف ألعابك، نظّم مكتبتك، وتحكّم بتجربتك.**

<p>
  <a href="https://marcorx6app.dpdns.org/#download"><strong>OFFICIAL DOWNLOAD</strong></a>
  &nbsp; · &nbsp;
  <a href="https://github.com/XPANGWAN/Marco-RX6/releases/latest"><strong>LATEST RELEASE</strong></a>
  &nbsp; · &nbsp;
  <a href="https://t.me/MARCO_RX1"><strong>TELEGRAM COMMUNITY</strong></a>
  &nbsp; · &nbsp;
  <a href="https://youtube.com/@marco_rx7"><strong>YOUTUBE</strong></a>
</p>

<p>
  <img src="https://img.shields.io/github/v/release/XPANGWAN/Marco-RX6?style=flat-square&label=Latest%20release&color=777777" alt="Latest release">
  <img src="https://img.shields.io/badge/Android-8.0%2B-777777?style=flat-square&logo=android&logoColor=white" alt="Android 8.0 or later">
  <img src="https://img.shields.io/badge/Current%20version-8.89-777777?style=flat-square" alt="Current version 8.89">
  <img src="https://img.shields.io/badge/Languages-4-777777?style=flat-square" alt="Four languages">
</p>

</div>

---

## About MARCO RX6

**MARCO RX6** is an Android companion app for discovering and organizing a PlayStation game catalog. It brings game browsing, search, details, favorites, downloads, notifications, and selected account tools together in one interface.

Whether you are browsing the catalog as a guest or using an account, MARCO helps you find game information and keep the items you care about organized.

> **Please note:** MARCO RX6 is a game-library and download-management companion. It is not a PlayStation emulator, does not run console games, and does not provide PlayStation Network access or online play.

## Latest release: 8.89

The 8.89 release introduces the rebuilt in-app browser and download flow, while preserving the existing game download and PS4 transfer paths:

- Rebuilt the browser workspace with tab management, safer navigation, popup controls, and renderer recovery.
- Added request-level ad and popup filtering with cached filter lists.
- Reworked browser downloads around Android DownloadManager while retaining the existing resumable game-download workflow.
- Restored PKG detection and the choice between downloading to the phone or transferring to PS4 through BinLoader.
- Added ADM and 1DM handoff with installation checks and Google Play guidance.
- Added Arabic, English, French, and Spanish translations for the new download-manager prompts.
- Fixed a WebView background-thread crash during request interception.
- Gave each link-change event a revision-aware identity, so returning to a previously used URL set can generate a fresh notification.
- Expanded link-change discovery to scan multiple updated-feed pages per cycle.
- Prevented duplicate FCM deliveries from downloading and re-posting the cover after a notification was already handled.
- Paginated Android link-update metadata reads so older games do not disappear from the badge lookup after the first 500 records.
- Compared normalized download destinations rather than JSON order or translated labels, and preserved known links when a partial feed extraction is empty.
- Preserved existing game library layout and navigation.

The release workflow builds from `main` after running unit tests, Android lint, signed APK and certificate checks, and native payload-integrity validation. The official download API reads the latest stable release and exposes its uploaded APK variants through the MARCO RX6 website.

## Explore the app

| Feature | What it does |
|---|---|
| **Game library** | Browse the available catalog and explore games by PlayStation platform. |
| **Search and filters** | Find titles more easily and narrow the catalog by platform and available categories. |
| **Game details** | Open a game's information page, view available artwork and media, and discover related titles. |
| **Favorites** | Keep selected games in a personal favorites list for quick access. |
| **Ratings** | View and submit game ratings where the feature is available. |
| **Download manager** | Follow download activity and use supported controls such as pause, resume, and cancel. |
| **Notifications** | Receive supported app alerts, including game-related notifications and update announcements. |
| **Accounts** | Use guest access or sign in with Google or email, where available. |
| **Google Drive tools** | Use the integrated Drive features for supported file upload and download workflows. |
| **FTP file manager** | Connect to a compatible FTP server on PS4/PS5 to browse, upload, download, rename, move, and delete files and folders. Background transfers use a foreground service. |
| **Archive extraction** | Extract ZIP, 7z, and RAR archives, including split and password-protected archives, locally or to a console over FTP. The source archive may be staged temporarily in app cache. |
| **Direct PS4 transfer** | Send supported PKG links to PS4 through BinLoader on TCP 9090, with package-header and transfer-completeness checks. |
| **Appearance** | Preserve the existing accent palettes and light/dark modes; redesigned screens use vector icons. |
| **Blogger tools** | Authorized administrators can create, edit, and publish game posts. |
| **Personalization** | Choose a supported language and adjust the available appearance and display settings. |

### Supported platforms and catalog sections

The catalog covers these PlayStation generations:

- **PS1**
- **PS2**
- **PS3**
- **PS4**
- **PS5**

Available sections depend on the platform and the catalog content. They can include games, Arabic games, add-ons or DLC, avatars, themes, applications and tools, and emulators.

**Catalog note:** The app displays catalog information and links supplied by its configured sources. The availability of an individual title or download can change.

## Languages and accessibility

MARCO RX6 supports four interface languages:

- العربية — Arabic, with right-to-left layout support
- English
- Français — French
- Español — Spanish

The app also provides supported light and dark appearance options. The exact settings available may vary by app version.

## Download MARCO RX6

<div align="center">

### Get the latest version

**Latest verified release: 8.89** · Version code **106** · [Release notes](docs/RELEASE_NOTES_V8.89.md)

<a href="https://marcorx6app.dpdns.org/#download"><strong>Download from the official MARCO website</strong></a>

<br>

<a href="https://github.com/XPANGWAN/Marco-RX6/releases/latest"><strong>View the latest GitHub release and APK files</strong></a>

</div>

Choose the APK package that matches your device:

| APK package | Intended device |
|---|---|
| **ARM64** | Most modern Android phones and tablets |
| **ARM32** | Compatible 32-bit ARM devices |
| **Universal** | A combined package for general compatibility |

**Minimum Android version:** Android 8.0 (API 26).

### Installation

1. Open the official download page or the latest GitHub release.
2. Download the APK variant compatible with your device.
3. Open the downloaded APK and follow Android's installation prompts.
4. If Android asks for permission to install apps from that source, allow it for your browser or file manager, then continue.
5. Open MARCO RX6.

To update an existing installation, install the newer official APK over the current version. Keep the existing app installed; Android should retain app data when the package signature is compatible. Always download releases from the official links above.

## PS4 BinLoader (port 9090)

On supported setups, MARCO RX6 can send a compatible PKG download directly to a PS4 through BinLoader on TCP port **9090**. The phone and PS4 must be able to communicate over the same reachable network, and the PS4 must be prepared to receive the transfer. The app validates the package header and tracks transferred byte ranges before reporting completion. If a source does not support range requests, a temporary cache fallback may be used. Exact compatibility depends on the package source, network, and PS4 environment. This feature is intended for user-owned or otherwise lawfully obtained packages.

## FTP file manager and archive extraction

The FTP manager requires a compatible FTP server to be enabled on the PS4 or PS5 and reachable from the phone. Standard FTP is not encrypted, so use it only on a trusted local network. Direct-to-console archive extraction streams the extracted files over FTP; the original archive may be staged temporarily in app cache and is cleaned up after processing.

## Mandatory app updates

When the official update service announces a newer required version, the app blocks normal use until the update is installed. The update screen offers an in-app APK download or the official MARCO website. Always install official signed builds.

## Notifications

MARCO includes notification features for supported events, such as app updates and game-related activity.

- Allow notification permission when Android asks, or enable it in Android Settings.
- Notification preferences can be managed from the app's notification settings when available.
- Tapping an update notification is intended to take you to the official MARCO download page.

Notification delivery can depend on device settings, network connectivity, and Android background restrictions.

## Community and support

- **Telegram:** [MARCO community](https://t.me/MARCO_RX1)
- **YouTube:** [MARCO channel](https://youtube.com/@marco_rx7)
- **Bug reports and suggestions:** [GitHub Issues](https://github.com/XPANGWAN/Marco-RX6/issues)
- **Official website:** [marcorx6app.dpdns.org](https://marcorx6app.dpdns.org/)

When reporting a problem, include your app version, Android version, device model, and clear steps to reproduce the issue. Do not post passwords, access tokens, private keys, or other confidential information.

## Project information

| Item | Details |
|---|---|
| Application name | MARCO RX6 |
| Android application ID | `com.marcorx6.library` |
| Latest verified release | **8.89** ([release notes](docs/RELEASE_NOTES_V8.89.md)) |
| Version configured in the current source | **8.89** |
| Version code | **106** |
| Release channel | **Stable GitHub Release published; build and APK artifacts verified** |
| Minimum Android | 8.0 (API 26) |
| Compile / target SDK | 36 |
| Main development language | Kotlin |
| Main repository branch | `main` |

The project integrates Android platform components and services including Firebase Authentication, Cloud Firestore, Firebase Cloud Messaging, Google Sign-In, Google Drive, Blogger, and WorkManager.

### Developer documentation

- [Architecture overview](docs/ARCHITECTURE.md)
- [Release notes](docs/)
- [Release quality checklist](docs/RELEASE_QUALITY_CHECKLIST.md)
- [Android build workflow](.github/workflows/build-apk.yml)
- [Privacy policy](docs/privacy-policy.html)
- [Account deletion information](docs/delete-account.html)

## Privacy, security, and software protection

Release APKs enable Android R8 code shrinking and obfuscation to make casual inspection and repackaging more difficult. This is a deterrent only: no client-side Android app can be made impossible to decompile or reverse engineer. Do not store private server credentials or signing secrets in the APK.

Original project code, UI, artwork, and branding are protected by the [copyright notice](COPYRIGHT.md). Copying, repackaging, redistribution, or reverse engineering intended to reproduce protected proprietary implementation is not authorized without prior written permission, except where applicable law provides otherwise. Third-party components remain subject to their own licenses.


- Review the [privacy policy](docs/privacy-policy.html) to learn about app data practices.
- Use the in-app account options and [account deletion information](docs/delete-account.html) for account-related requests.
- Never commit service-account files, signing keystores, passwords, OAuth secrets, or personal access tokens to the repository.
- Download the app only from the official MARCO website or this GitHub repository.

---

<div align="center">

**MARCO RX6**

*Your library, clearly organized.*

**مكتبتك، مرتّبة بوضوح.**

</div>

---

# الدليل باللغة العربية

<div dir="rtl" align="right">

## ما هو MARCO RX6؟

**MARCO RX6** تطبيق لنظام Android يساعدك على استكشاف كتالوج ألعاب PlayStation وتنظيمه من مكان واحد. يجمع التطبيق بين تصفح الألعاب والبحث عنها وعرض تفاصيلها وإضافتها إلى المفضلة ومتابعة التنزيلات واستقبال الإشعارات، إلى جانب مجموعة من الأدوات المرتبطة بالحسابات والإدارة.

يمكنك استخدام التطبيق كزائر أو تسجيل الدخول للاستفادة من الميزات التي تتطلب حساباً.

> **تنبيه مهم:** MARCO RX6 تطبيق لإدارة مكتبة الألعاب ومعلوماتها وروابطها. ليس محاكي PlayStation، ولا يشغّل ألعاب أجهزة PlayStation، ولا يوفر خدمة PlayStation Network أو اللعب عبر الإنترنت.

## أحدث إصدار: 8.89

يركّز الإصدار 8.89 على معالجة التحديث المتكرر لمكتبة الألعاب أثناء التصفح:

- الاحتفاظ بكائنات الألعاب الحالية عندما يعيد Blogger المحتوى نفسه، لمنع إعادة بناء البطاقات وتحميل الأغلفة بلا داعٍ.
- إعادة رسم المكتبة فقط عند إضافة لعبة أو تغيّر بياناتها فعلياً.
- تجنّب إعادة كتابة بيانات المكتبة المحلية عندما لا توجد تغييرات.
- فصل تحديث صلاحيات Blogger عن إعادة رسم واجهة المكتبة.
- جعل المزامنة التلقائية للكتالوج كل 15 دقيقة، مع الإبقاء على المزامنة اليدوية ومزامنة بدء التشغيل.
- الحفاظ على المفضلة والتصحيحات اليدوية للمنصة والأغلفة المحلية وروابط التنزيل وإشعارات تحديث الروابط.



## أهم مزايا التطبيق

| الميزة | شرح مبسّط |
|---|---|
| **مكتبة الألعاب** | تصفح كتالوج الألعاب واستكشف العناوين حسب منصة PlayStation. |
| **البحث والتصفية** | ابحث عن لعبة محددة وضيّق النتائج حسب المنصة والتصنيفات المتاحة. |
| **تفاصيل الألعاب** | اطّلع على معلومات اللعبة وصورها ووسائطها المتاحة، واكتشف ألعاباً مشابهة. |
| **المفضلة** | أضف الألعاب التي تهمك إلى قائمة خاصة للوصول إليها بسرعة. |
| **التقييمات** | شاهد تقييمات الألعاب وأرسل تقييمك عندما تكون الميزة متاحة. |
| **مدير التنزيلات** | تابع عمليات التنزيل واستخدم الخيارات المدعومة مثل الإيقاف المؤقت والاستئناف والإلغاء. |
| **الإشعارات** | استقبل التنبيهات المدعومة، بما فيها إشعارات الألعاب وإعلانات تحديث التطبيق. |
| **الحسابات** | استخدم التطبيق كزائر أو سجّل الدخول عبر Google أو البريد الإلكتروني، حسب الخيارات المتاحة. |
| **أدوات Google Drive** | استخدم ميزات Drive المدعومة لرفع الملفات وتنزيلها. |
| **مدير ملفات FTP** | الاتصال بخادم FTP مفعّل على PS4/PS5 لتصفح ورفع وتنزيل ونقل وإعادة تسمية وحذف الملفات والمجلدات، مع استمرار النقل بالخلفية. |
| **فك ضغط الملفات** | ZIP و7Z وRAR، بما فيها الأرشيفات المقسمة والمحمية بكلمة مرور، على الهاتف أو عبر FTP إلى الجهاز. قد يُخزّن الأرشيف الأصلي مؤقتًا في ذاكرة التطبيق أثناء المعالجة. |
| **التحميل المباشر إلى PS4** | إرسال ملفات PKG المدعومة إلى PS4 عبر BinLoader على TCP 9090 مع التحقق من بيانات الحزمة واكتمال النقل. |
| **الألوان والمظهر** | الحفاظ على لوحات الألوان الحالية والوضعين الفاتح والداكن مع استخدام أيقونات متجهية. |
| **أدوات Blogger** | يستطيع المشرفون المخوّلون إنشاء منشورات الألعاب وتعديلها ونشرها. |
| **التخصيص** | اختر لغة التطبيق واضبط خيارات المظهر والعرض المتاحة. |

### منصات PlayStation وأقسام الكتالوج

يدعم الكتالوج أجيال المنصات التالية:

- **PS1**
- **PS2**
- **PS3**
- **PS4**
- **PS5**

تختلف الأقسام المتاحة حسب المنصة ومحتوى الكتالوج، وقد تشمل: الألعاب، والألعاب العربية، والإضافات (DLC)، والصور الرمزية، والثيمات، والتطبيقات والأدوات، والمحاكيات.

**ملاحظة:** يعرض التطبيق معلومات الألعاب والروابط التي توفرها مصادره المتصلة. وقد يتغير توفر لعبة أو رابط تنزيل في أي وقت.

## اللغات والمظهر

يدعم MARCO RX6 أربع لغات:

- العربية، مع دعم اتجاه الكتابة من اليمين إلى اليسار.
- الإنجليزية.
- الفرنسية.
- الإسبانية.

كما يوفر خيارات للمظهر الفاتح والداكن، وفق الإعدادات المتاحة في إصدار التطبيق.

## تنزيل التطبيق وتثبيته

<div align="center">

### احصل على أحدث إصدار

<a href="https://marcorx6app.dpdns.org/#download"><strong>التحميل من موقع MARCO الرسمي</strong></a>

<br>

<a href="https://github.com/XPANGWAN/Marco-RX6/releases/latest"><strong>عرض أحدث إصدار وملفات APK على GitHub</strong></a>

</div>

اختر الحزمة المناسبة لجهازك:

| نوع الحزمة | الأجهزة المناسبة |
|---|---|
| **ARM64** | معظم هواتف وأجهزة Android الحديثة. |
| **ARM32** | الأجهزة المتوافقة مع معمارية ARM ذات 32 بت. |
| **Universal** | حزمة عامة للتوافق مع أنواع متعددة من الأجهزة. |

**الحد الأدنى للتشغيل:** Android 8.0 (API 26).

### خطوات التثبيت

1. افتح صفحة التحميل الرسمية أو صفحة أحدث إصدار على GitHub.
2. نزّل ملف APK المتوافق مع جهازك.
3. افتح الملف واتبع تعليمات التثبيت التي يعرضها Android.
4. إذا طلب النظام السماح بالتثبيت من هذا المصدر، فعّل الإذن للمتصفح أو مدير الملفات ثم تابع.
5. افتح تطبيق MARCO RX6.

**لتحديث التطبيق:** ثبّت ملف APK الأحدث فوق النسخة الحالية. لا تحذف التطبيق أولاً؛ يفترض أن يحتفظ Android ببيانات التطبيق ما دام توقيع الحزمة متوافقاً. احرص دائماً على تنزيل التحديث من الروابط الرسمية.

## الإشعارات

يدعم MARCO إشعارات لبعض الأحداث، مثل توفر تحديث للتطبيق والنشاط المرتبط بالألعاب.

- اسمح للتطبيق بإرسال الإشعارات عندما يطلب Android ذلك، أو فعّل الإذن من إعدادات النظام.
- يمكنك إدارة تفضيلات الإشعارات من إعداداتها داخل التطبيق عندما تكون متاحة.
- من المفترض أن ينقلك الضغط على إشعار تحديث التطبيق إلى صفحة التحميل الرسمية لـ MARCO.

قد يتأثر وصول الإشعارات بإعدادات الجهاز والاتصال بالإنترنت وقيود تشغيل التطبيقات في الخلفية.

## المجتمع والدعم

- **Telegram:** [مجتمع MARCO](https://t.me/MARCO_RX1)
- **YouTube:** [قناة MARCO](https://youtube.com/@marco_rx7)
- **المشكلات والاقتراحات:** [إرسال بلاغ عبر GitHub](https://github.com/XPANGWAN/Marco-RX6/issues)
- **الموقع الرسمي:** [marcorx6app.dpdns.org](https://marcorx6app.dpdns.org/)

عند الإبلاغ عن مشكلة، اذكر رقم إصدار التطبيق وإصدار Android وطراز الجهاز والخطوات التي أدت إلى المشكلة. لا تنشر كلمات المرور أو رموز الوصول أو المفاتيح الخاصة أو أي بيانات سرية.

## معلومات المشروع

| العنصر | التفاصيل |
|---|---|
| اسم التطبيق | MARCO RX6 |
| معرّف تطبيق Android | `com.marcorx6.library` |
| أحدث إصدار تم التحقق من بنائه ونشره | **8.89** ([ملاحظات الإصدار](docs/RELEASE_NOTES_V8.89.md)) |
| إصدار المصدر الحالي | **8.89** |
| رمز الإصدار | **106** |
| قناة الإصدار | **تم نشر إصدار GitHub والتحقق من نجاح البناء وملفات APK** |
| الحد الأدنى لـ Android | 8.0 (API 26) |
| Compile / Target SDK | 36 |
| لغة التطوير الأساسية | Kotlin |
| الفرع الرئيسي للمشروع | `main` |

يتكامل المشروع مع مكونات وخدمات Android، ومنها Firebase Authentication وCloud Firestore وFirebase Cloud Messaging وGoogle Sign-In وGoogle Drive وBlogger وWorkManager.

### وثائق المطورين

- [نظرة عامة على معمارية التطبيق](docs/ARCHITECTURE.md)
- [ملاحظات الإصدارات](docs/)
- [قائمة التحقق من جودة الإصدار](docs/RELEASE_QUALITY_CHECKLIST.md)
- [سير عمل بناء Android](.github/workflows/build-apk.yml)
- [Release publishing and repository migration](docs/RELEASE_PUBLISHING.md)
- [سياسة الخصوصية](docs/privacy-policy.html)
- [معلومات حذف الحساب](docs/delete-account.html)

## مدير FTP وفك ضغط الملفات

يتطلب مدير FTP تشغيل خادم FTP متوافق على جهاز PS4 أو PS5 وإمكانية الوصول إليه من الهاتف. اتصال FTP القياسي غير مشفر، لذلك استخدمه على شبكة محلية موثوقة فقط. عند فك الضغط مباشرة إلى الجهاز، تُرسل الملفات الناتجة عبر FTP؛ وقد يُخزّن الأرشيف الأصلي مؤقتًا في ذاكرة التطبيق ثم يُحذف بعد المعالجة.

## الخصوصية والأمان

- اقرأ [سياسة الخصوصية](docs/privacy-policy.html) لمعرفة كيفية تعامل التطبيق مع البيانات.
- راجع خيارات الحساب داخل التطبيق و[معلومات حذف الحساب](docs/delete-account.html) للطلبات المتعلقة بالحساب.
- لا ترفع ملفات حسابات الخدمة أو مفاتيح توقيع التطبيق أو كلمات المرور أو أسرار OAuth أو رموز الوصول الشخصية إلى المستودع.
- نزّل التطبيق من موقع MARCO الرسمي أو من مستودع GitHub هذا فقط.

---

<div align="center">

**MARCO RX6**

*مكتبتك، مرتّبة بوضوح.*

</div>

</div>


## Copyright and third-party licenses

Original MARCO RX6 project materials are protected by the project's
[Copyright and ownership notice](COPYRIGHT.md) and [LICENSE](LICENSE).
Third-party libraries and assets remain governed by their respective licenses;
see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md). Public repository access
does not grant permission to reuse proprietary MARCO RX6 code or branding.
