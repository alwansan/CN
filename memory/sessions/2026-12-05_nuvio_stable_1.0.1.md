# نقل CN إلى NuvioMobile 1.0.1 المستقر — 5 ديسمبر 2026

- القاعدة هي وسم `1.0.1` عند `3cfc311b494f25213f5b95a3afdfa619b83ceb50`. فرع CN السابق `integration/nuvio-initial` عند `061aa701d4fbd121bd72bce843e5c342037e0b98`، وقاعدته `228e1fab929194ae7f3df5273165d080ca9115ee`.
- نُقل الفرق بين قاعدة الفرع السابق ورأسه إلى الإصدار المستقر. حافظنا على إدارة إضافات وصفوف تنزيل `1.0.1` وأضفنا زر إعدادات سينمانا وحالة التحويل وحدود التنزيل إلى مكوّناتها؛ استبقينا مسار ExoPlayer للملفات المحلية `content://`. ملفات Cinemana Home وطبقة QuickJS ومحرك التنزيلات ونسخة الحساب جزء من الفرق المنقول.
- اختبارات وحزمة `c552d8b` تخص الفرع السابق. نتائج Android وARM64 لهذا الفرع تُسجل في [الحالة](../STATE.json) بعد تشغيلها.

## الفحوص على GitHub

- نُشر الفرع بعد نجاح فحوص C2 والجسر المدمج في [عملية النقل](https://github.com/alwansan/CN/actions/runs/47464461246). رأس كود الفحوص الأول `cba712f`.
- [بناء ARM64](https://github.com/alwansan/CN/actions/runs/47464548407) · [اختبارات Android](https://github.com/alwansan/CN/actions/runs/47464548206) · [اختبارات Rust](https://github.com/alwansan/CN/actions/runs/47464548315).
- [فحص تشغيل Android](https://github.com/alwansan/CN/actions/runs/47464548220) وجد مشغّل ARM64، لكن خطوة اختيار APK سبقت نشر أول حزمة للفرع؛ يُعاد تشغيلها بعد البناء.

- وسم `1.0.1` يعطي الرقم `160` على Android مقابل `162` في حزمة CN السابقة الموجودة على الهاتف. حدّ CN الأدنى `163` يسمح بالترقية من ناحية رقم النسخة، مع اسم الإصدار `1.0.1`. تبقى شهادة التوقيع شرطًا للترقية فوق النسخة المثبّتة.
- نجح [فحص Rust وJNI](https://github.com/alwansan/CN/actions/runs/47464548315/job/145497982689). نسخة Android ذات الرقم `163` عند `023f288`: [البناء](https://github.com/alwansan/CN/actions/runs/47464763772) · [اختبارات Android](https://github.com/alwansan/CN/actions/runs/47464763698).
- [فحص `023f288`](https://github.com/alwansan/CN/actions/runs/47464763698/job/145498801324) أوقف ترجمة Kotlin بسبب فرق نماذج `1.0.1`: غياب عنوان الترجمة ومعلومة ClearKey واستيراد `rememberSaveable`. أبقى `fb4a1c3` اسم المسار منفصلاً عن صيغة الترجمة وحجب تنزيل المحتوى الذي يشير إلى ClearKey. أضيف فحص قراءة الإشارة. [Android](https://github.com/alwansan/CN/actions/runs/47465493843) · [ARM64](https://github.com/alwansan/CN/actions/runs/47465493855).
- نجح [فحص Android](https://github.com/alwansan/CN/actions/runs/47465493843/job/145501119267) من `fb4a1c3`. [محاولة ARM64 الأولى](https://github.com/alwansan/CN/actions/runs/47465493855/attempts/1) وصلت بعد ترجمة Kotlin وتوقفت بإشارة إيقاف عامل GitHub. أعيد تشغيل المهمة من المصدر نفسه.
- نجحت 71 حالة Android بلا تخطٍ أو فشل، منها الرجوع من التفاصيل إلى نفس الرف والإزاحة بلا طلب جديد. [نتائج الاختبار](https://github.com/alwansan/CN/actions/runs/47465493843/artifacts/15909262706). نجحت المحاولة الثانية للبناء ونشرت [APK ‏ARM64](https://github.com/alwansan/CN/actions/runs/47465493855/artifacts/15908969499) من `fb4a1c3`. أعيد فحص التشغيل بعد إتاحة الحزمة.
- حُفظت الحزمة في `/storage/emulated/0/Download/ADM/c/cn/CN_ARM64_Nuvio_1.0.1_fb4a1c3.apk` بعد التحقق من SHA-256 للأرشيف والـAPK، وتوقيع APK، واسم الحزمة `com.nuvio.cn` والنسخة `1.0.1` رقم `163` ومعمارية `arm64-v8a`. النسخة الموجودة على الهاتف تطابق `c552d8b` وشهادتها `60d9137c…`، بينما شهادة الحزمة الجديدة `c19db8a5…`؛ بقيت النسخة المثبّتة وبياناتها على حالها.
- نجح [اختبار التطبيق على Android 15 ARM64](https://github.com/alwansan/CN/actions/runs/47464548220/job/145508800826) بنفس بصمة APK: الاستئناف HTTP 206 بعد Force stop، دمج SRT وASS في MKV والتنظيف، استرداد نشر MKV، مجلد `No Sub`، `account.bin` بصيغة CNML واستعادة الملف الشخصي من `.bak` والوسائط و46 ثانية من تقدّم المشاهدة. اختُبرت حالة فشل HTTP أيضًا. [فحص ترجمات سينمانا الحية](https://github.com/alwansan/CN/actions/runs/47468127273) مستقل.
