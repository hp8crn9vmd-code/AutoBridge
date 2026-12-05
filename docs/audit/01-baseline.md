# المرحلة 01 — تقرير التدقيق (خط الأساس)

- **نقطة الأساس:** commit `c998b83`، الإصدار 5.7.0 (`autobridge-5.7.0.apk`، الحجم 31.4 ميغابايت؛ نسخة lab الحجم 38.7 ميغابايت).
- **النطاق:** قراءة فقط. هذه المرحلة لم تغيّر أي سلوك. الإصلاحات المقترحة هنا تنفَّذ في المراحل 02 و03 و07.
- **طريقة الجرد:**
  - بحث نصي في `android/app/src/main/java/com/autobridge/app`.
  - تحقق يدوي من كل إعداد لا يقرؤه المحرك مباشرة.
  - مقاييس الأداء من سجل CI للـ commit نفسه.

## 1. حجم الكود

يضم التطبيق 50,640 سطر Kotlin موزعة على الحزم التالية:

| الحزمة | ملفات | أسطر | الدور |
|---|---|---|---|
| `aa` | 54 | 12,575 | نواة الوسائط: الفيديو والصوت والمرمّز والإعدادات (اسم تاريخي من Android Auto) |
| `launcher` | 42 | 7,832 | واجهة السيارة (Compose) |
| `ui` | 30 | 7,669 | واجهة الهاتف والإعدادات |
| `dex` | 63 | 7,481 | سطح المكتب الافتراضي (VDM/Shizuku/adb) |
| الجذر | 23 | 6,979 | `BridgeService` و`CarLifeSession` والبروتوكول |
| `link/*` | 28 | 4,679 | Bluetooth وWi‑Fi وصندوق CarLife والتشغيل التلقائي |
| `carapp` | 9 | 1,663 | مضيف Car App Library للملاحة |
| البقية | 13 | 1,762 | `diag` و`update` و`embed` و`notify` و`about` و`desktop` |

**الملفات الضخمة:**

| الملف | أسطر |
|---|---|
| `aa/AaBridge.kt` | 3620 |
| `CarLifeSession.kt` | 1781 |
| `BridgeService.kt` | 1713 |
| `ui/SettingsScreen.kt` | 1382 |
| `ui/WirelessSettings.kt` | 967 |
| `Protocol.kt` | 840 |
| `aa/AaMeta.kt` | 820 |

**الاختبارات والتوثيق:** 127 ملف اختبار فيها 1366 اختبارًا، و103 ملفات ADR.

## 2. الاعتماديات

لا توجد اعتماديات زائدة. كل اعتمادية لها مستخدم في الكود:

| الاعتمادية | السبب |
|---|---|
| `androidx.annotation` 1.8.1 | التعليقات التوضيحية |
| `com.flyfishxu:kadb` 2.1.5 | تفعيل سطح المكتب من الهاتف نفسه (اقتران adb لاسلكي) |
| `kotlinx-coroutines-core` 1.11.0 | لا تُستخدم إلا مع `Kadb.pair` |
| Compose BOM 2025.10.01 (ui, foundation, runtime) و`activity-compose` 1.11.0 | واجهة السيارة دون material3 |
| `androidx.car.app` 1.7.0 | مضيف Car App للملاحة (ADR 0022) |
| `junit` و`org.json` | للاختبارات فقط |

**ملاحظة للمرحلة 02:** وزن `coroutines` لا يقابله إلا استدعاء واحد. يُدرس استبداله باستدعاء متزامن إن سمحت `kadb` بذلك.

## 3. الصلاحيات

في الملف 28 صلاحية:

| الصلاحية | من يستخدمها | الحكم |
|---|---|---|
| `FOREGROUND_SERVICE`, `…_CONNECTED_DEVICE` | `BridgeService` | لازمة |
| `FOREGROUND_SERVICE_MICROPHONE`, `RECORD_AUDIO` | الميكروفون للسيارة (`SoundSection`, `Readiness`) | لازمة |
| `INTERNET`, شبكة/Wi‑Fi (4), `ACCESS_LOCAL_NETWORK` | الاتصال اللاسلكي والتحديث و adb المحلي | لازمة |
| `POST_NOTIFICATIONS`, `WAKE_LOCK` | الإشعار الدائم و`DisplayWakeLocks` | لازمة |
| `BLUETOOTH`, `BLUETOOTH_ADMIN` (حتى API 30) و`BLUETOOTH_CONNECT` | `CarPairing`, `CarAutoStart`, `AudioDiag` | لازمة |
| `NEARBY_WIFI_DEVICES`, الموقع (حتى API 32) | `P2pJoin` و`CarAppLocation` | لازمة |
| `REQUEST_COMPANION_*` (2) | `CarPairing` (CompanionDeviceManager) للتشغيل من الخلفية | لازمة |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | `Readiness` | لازمة |
| `REQUEST_INSTALL_PACKAGES` | `Updater` (تثبيت التحديث) | لازمة |
| `READ_CONTACTS`, `CALL_PHONE`, `ANSWER_PHONE_CALLS`, `READ_CALL_LOG` | `launcher/PhoneController` (شاشة الهاتف في السيارة) | لازمة |
| `READ_PHONE_STATE` | تطلبها `SoundSection` لخيار «إبلاغ السيارة بالمكالمات»، لكن المستهلك الوحيد `PhoneCalls` لا يُنشأ (انظر P1) | **مشكوك فيها**: تُحذف أو يُعاد ربطها في المرحلة 07 |
| `TEMPLATE_RENDERER` (مخصصة) | مضيف Car App (ADR 0022) | لازمة |

## 4. جرد الإعدادات

في التطبيق 90 إعدادًا موزعة على ستة مخازن:

| المخزن | عدد الإعدادات |
|---|---|
| `AaSettings` | 37 |
| `LauncherPrefs` | 36 |
| `DexPrefs` | 8 |
| `WlModePrefs` | 5 |
| `UpdatePrefs` | 3 |
| `CarProfile` | 1 |

### 4.1 يقرؤها المحرك (فعّالة)

**الفيديو:**
- `videoMode` و`transcode`
- `customRes/W/H`: عبر `videoGeometry` → `CustomVideoMode.resolve`
- `fpsSetting` و`videoTimeMs`
- `lastHuW/H`: تُكتب عبر `saveHuSize` وتُقرأ في المطوّر
- `carPreset`

**الصوت:**
- `usbAudio` = `DexPrefs.usbPlaybackAudio`: المفتاح نفسه في المخزن نفسه
- `musicRate` و`mediaChunk` و`voiceChunk` و`ttsPreroll` و`navChannel`
- `eq`، وهو نطاقات المعادل التي تطبقها `Equalizer`
- `micMode` و`micVrStatus`

**اللمس:**
- `touchDecimation` و`dupDownFilter` و`volumeSwipe`

**البيانات للعدّاد:**
- `metaMusic` و`metaArt16k` و`metaNavi` و`naviField6` و`progressSeconds`

**أخرى:**
- `bridgeMode` و`carMake` و`connMode`
- إعدادات `DexPrefs` كلها، و`WlModePrefs` كلها
- `LauncherPrefs` كلها: تقرؤها `LauncherModel` أو `LauncherActions`

### 4.2 واجهة فقط، ومقبولة

- `eqPreset` و`eqCustom`: اختيار القالب يكتب `eq` الذي يقرؤه المحرك.
- `appsWarningShown` و`lastCheck` و`dismissed`: حالة واجهة أو تحديث.
- `aaDensity`: بقية من Android Auto، ما زالت ظاهرة في `CarChooser` و`SettingsScreen`. يجب التحقق هل تؤثر في CarLife. **تُراجع في 07.**

### 4.3 إعدادات شبحية

هذه أزرار لا تغيّر أي سلوك:

| الإعداد | أين يظهر | الحقيقة |
|---|---|---|
| `callsToHu` «إبلاغ السيارة بالمكالمات» | `SoundSection` (إعدادات الصوت) | منذ `cf9000b` تمرّر `BridgeService.kt:1295` القيمة `CallStateSource.NONE` بدل `PhoneCalls(this, aaPrefs.callsToHu)`. `PhoneCalls.kt` موجود لكن لا يُنشأ |
| `ownIdr` | شاشة المطوّر | لا يقرؤه أحد. `AaBridge.ownIdrBlocked` يعتمد على الإحصاءات لا على الإعداد |
| `serverWorked` | لا مكان | لا قارئ ولا كاتب، بقية من Android Auto |

> **تصحيح (المرحلة 02):** `naviIcon` و`naviTime` ليسا شبحيين، فهما يعملان عبر `AaSettings.naviField6` الذي يقرؤه `BridgeService`.

> **تحديث (المرحلة 02، ADR 0108):** `carMake` و`appsWarningShown` كانا أيضًا بلا أثر، فالقسم الذي يعرضهما في الإعدادات لم يكن يُستدعى. حُذفا.

## 5. حالة الميزات

| الميزة | الحالة |
|---|---|
| CarLife عبر USB (مصافحة وفيديو وصوت ولمس) | تعمل، ومغطاة بالاختبار الشامل من 100 دورة |
| الوضع المربع للسيارة e:NS1 (`SQUARE_1080`) | منفّذ ويعمل في المحاكي، وينتظر التأكيد في السيارة |
| سطح المكتب الافتراضي (dex) | يعمل، والتعافي فيه محاولتان |
| الاتصال اللاسلكي وصندوق CarLife | تجريبي (`docs/wireless-*.md`) |
| واجهة السيارة (launcher) ومضيف Car App | يعملان |
| إبلاغ السيارة بالمكالمات | **معطّل** (P1) |
| تشفير CONTENT_ENCRYPTION | يُكتشف فقط، وهو مؤجّل عن قصد |
| بقايا Android Auto | `AA_ENABLED = false`، و`AaBridgeCore` ما زال قلب الوسائط |

## 6. خط أساس الأداء

من CI على `c998b83`، باستخدام المحاكي على JVM:

| المقياس | القيمة |
|---|---|
| المصافحة (100 دورة) | الوسيط 1 ms، p95 2 ms، الأقصى 13 ms |
| من INIT إلى أول إطار | 0 ms |
| من آخر إطار إلى اللمس | 349 ms، منها 300 ms تأخير لمس مقصود في الاختبار |
| الإطارات في الجلسة | 60 |

هذه أرقام المنطق وحده. أرقام الجهاز الحقيقي (حرارة، معدّل بت، تأخير) تُجمع في المرحلة 05 من `SessionMeter` على السيارة.

## 7. قائمة المشكلات

| # | المشكلة | الأثر | المرحلة |
|---|---|---|---|
| P1 | `callsToHu` شبحي، و`PhoneCalls` لا يُنشأ، و`READ_PHONE_STATE` تُطلب بلا فائدة | المستخدم يظن أن السيارة تعرف بالمكالمة | 07: أُعيد ربطه (ADR 0111)، ينتظر تجربة السيارة |
| P2 | فشل USB خمس مرات بالرسالة «phone not reading» قبل نجاح الجلسة (سجل التابلت) | تأخير الاتصال | 03، ويحتاج سجل الهاتف |
| P3 | `ownIdr` و`serverWorked` شبحية | فوضى في شاشة المطوّر | 02 ✅ (ADR 0106) |
| P4 | `aaDensity` بقية من Android Auto ظاهرة للمستخدم | إعداد قد لا يفعل شيئًا في CarLife | 07 ✅ حُذف (ADR 0110) |
| P5 | ملفات ضخمة: `AaBridge` 3620 سطرًا، و`CarLifeSession` و`BridgeService` أكثر من 1700 سطر لكل منهما | صعوبة الصيانة | 02، بعد تثبيت الاختبارات |
| P6 | ملء نافذة e:NS1 لم يُؤكَّد في السيارة | المشكلة الأصلية «نصف الشاشة» | 04 |
| P7 | لا سجلّ موحّد يجمع المطلوب والمدعوم والمطبّق والمقاس خارج الفيديو | لا نعرف هل طُبّق الإعداد فعلًا | 07 ✅ `SettingsLedger` (ADR 0112) |
| P8 | `kotlinx-coroutines` من أجل استدعاء واحد | وزن زائد | 02 (دراسة) |
