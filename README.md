<p align="center"><img src="docs/icon.png" width="128" alt="AutoBridge"></p>

# AutoBridge

**English.** AutoBridge is an Android app that shows its own car desktop (music, navigation, phone apps) on head units that only support Baidu CarLife 2.0 over USB. Android Auto is not used. It is a fork of [Headswap](https://github.com/YegorkaPomidorka/headswap) by Yegor (yegorkapomidorka) and contributors, rebranded with a new name, icon and package id (`com.autobridge.app`) so it installs side by side with Headswap. Unofficial, not affiliated with Google or Baidu. GPL-3.0.

**العربية.** AutoBridge تطبيق أندرويد يعرض واجهة سيارة خاصة به (موسيقى، ملاحة، تطبيقات الهاتف) على شاشات السيارات التي تدعم Baidu CarLife 2.0 فقط عبر USB، **بدون Android Auto**. يتطلب أندرويد 13 فأعلى وتفعيلًا لمرة واحدة (عبر تصحيح الأخطاء اللاسلكي). التطبيق مبني على نواة مشروع [Headswap](https://github.com/YegorkaPomidorka/headswap) مفتوح المصدر، باسم وأيقونة ومعرّف حزمة جديدة (`com.autobridge.app`) بحيث يُثبَّت بجانب Headswap دون تعارض. غير رسمي ولا يتبع Google أو Baidu. الترخيص GPL-3.0.

## الأصل (Upstream)

- المشروع الأصلي: https://github.com/YegorkaPomidorka/headswap — توثيقه الكامل (طريقة العمل، السيارات المدعومة) منسوخ في [docs/UPSTREAM_README.md](docs/UPSTREAM_README.md).
- الترخيص GPL-3.0 يبقى كما هو ([LICENSE](LICENSE))، وحقوق المؤلفين الأصليين محفوظة في شاشة «حول التطبيق».

## البناء

```
cd android
./gradlew assembleDebug
```

- يتطلب Android SDK (compileSdk 37) و JDK 17+.
- لا حاجة لشهادات Android Auto: وضع Android Auto معطّل (`BridgeMode.AA_ENABLED = false`) وكوده سيُحذف تدريجيًا.
- مفتاح التوقيع للإصدار: `~/.android-keys/autobridge-release.properties`.

## التحديثات

التطبيق يتحقق من الإصدارات في https://github.com/hp8crn9vmd-code/AutoBridge/releases (الوسم `vX.Y.Z` واسم الملف `autobridge-X.Y.Z.apk`).
