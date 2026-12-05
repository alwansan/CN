# مراجع CN والأدلة المتاحة

## المستودعات

| المرجع | كيف يُستخدم في CN |
| --- | --- |
| [NuvioMobile `cmp-rewrite`](https://github.com/NuvioMedia/NuvioMobile/tree/cmp-rewrite) | فرع المصدر الذي اعتمده المالك، ومصدر Kotlin Multiplatform وCompose Multiplatform وبناء Android والمكوّنات الأصلية. [README](https://github.com/NuvioMedia/NuvioMobile/blob/228e1fab929194ae7f3df5273165d080ca9115ee/README.md) و[الرخصة](https://github.com/NuvioMedia/NuvioMobile/blob/228e1fab929194ae7f3df5273165d080ca9115ee/LICENSE) عند الرأس المرصود. [`main`](https://github.com/NuvioMedia/NuvioMobile/tree/main) كان فرعًا منفصلًا وقت المراجعة. |
| [C2 `main` عند `fc5722c3`](https://github.com/alwansan/C2/tree/fc5722c39ea5a5e4bcd144db1ecaaa0d42a46671) | إضافة HTTP مستقلة مبنية بـNode.js. مرجع اكتشاف الكتالوج والتصنيفات والصفحات والتفاصيل والجودات والترجمات. README يوضح حدود اختبارات البيانات المصطنعة والاتصال من بيئة البناء. |
| [C2 `alwan-clean-nuvio` عند `714ebe0a`](https://github.com/alwansan/C2/tree/714ebe0ab14daeb04c6546436d0762ee721d82d9) | [حزم تعديل نسخة نظيفة من Nuvio](https://github.com/alwansan/C2/blob/714ebe0ab14daeb04c6546436d0762ee721d82d9/nuvio-mods/README_AR.md) و[تعديلات P11.2](https://github.com/alwansan/C2/blob/714ebe0ab14daeb04c6546436d0762ee721d82d9/nuvio-mods/p11_2/README_AR.md). وثائق الحزم تصف تضمين مزوّد سينمانا بوساطة QuickJS ومنهج التحقق من نقاط الحقن. P11.2 مرجع لاكتشاف الترجمات وإعادة فحصها وترتيب الملفات الجديدة. |
| [CP `feature/download-stability` عند `c68c0d80`](https://github.com/alwansan/CP/tree/c68c0d80722765409f8544d499938a656217967b) | [خريطة النقل والاسترداد](https://github.com/alwansan/CP/blob/c68c0d80722765409f8544d499938a656217967b/docs/DOWNLOAD_MAP_AR.md) مرجع فهم الطابور والاستئناف وملفات MP4/MKV على Android. استخدمها لاستخراج حالات الاختبار وسلوك الاسترداد. |
| [RAFT GT](https://github.com/alwansan/raf/blob/feature/android-native-port/clients/GT/RESTORE_AR.md)، [BLACK co-op](https://github.com/alwansan/BO/blob/experiment/black-coop/prompt/RESTORE_SESSION_AR.md)، [CP Native-Compose](https://github.com/alwansan/CP/blob/Native-Compose/prompt/RESTORE_SESSION_AR.md) | مراجع تنظيم رسالة الاستعادة، والذاكرة، وحالة Git، وسجلات الجلسات، وذكر أدلة الاختبار وحدودها. |

نقاط بداية لقراءة واجهة `cmp-rewrite` عند الرأس المرصود هي [غلاف التطبيق](https://github.com/NuvioMedia/NuvioMobile/blob/228e1fab929194ae7f3df5273165d080ca9115ee/composeApp/src/commonMain/kotlin/com/nuvio/app/AppShellComponents.kt) و[شاشة البحث](https://github.com/NuvioMedia/NuvioMobile/blob/228e1fab929194ae7f3df5273165d080ca9115ee/composeApp/src/commonMain/kotlin/com/nuvio/app/features/search/SearchScreen.kt) و[الثيم](https://github.com/NuvioMedia/NuvioMobile/blob/228e1fab929194ae7f3df5273165d080ca9115ee/composeApp/src/commonMain/kotlin/com/nuvio/app/core/ui/Theme.kt). تتبّع الاستدعاءات من هذه الملفات واختر المكوّن الفعلي عند تنفيذ كل تغيير.

## ملفات P11.1 المرفوعة

| الملف | نتيجة الفحص ودوره |
| --- | --- |
| `AlwanCinema_P11_1_Full_Source.zip` | اجتاز فحص CRC. شجرة Kotlin/Compose مبنية على Nuvio 0.5.9-beta بحسب المرجع. تحتوي تضمين سينمانا ومسارات Android للتنزيل والدمج وإعدادات الخط والبحث العمودي. SHA-256 `98e58424658206e1c8d37ee91495b197b99218b4669538af4e8ce6d559a00c5e`. |
| `AlwanCinema_P11_1_ModKit.zip` | اجتاز فحص CRC. يضم patch و`apply.py` و`test.py` ومرجع FileDownloader 1.7.7 وFFmpeg لـARM64. SHA-256 `4bf8fb7b05bcccfff4f4cacc224591ec916f72972aef5a7fbe094f3597f3bbdf`. |
| `AlwanCinema_P11_1_arm64 (1).apk` | اجتاز فحص CRC، وحجمه 53,107,453 بايت. SHA-256 `eb9251ff8e388b041f318c5663844e4ab015e333fc05029b8dea51e5d74dd5b0` مطابق للتقرير. تحقّقنا من نجاح [وظيفة البناء](https://github.com/alwansan/C2/actions/runs/38238264886/job/114774211522) في تشغيل P11.1 رقم `38238264886`. تحقق CN اقتصر على قراءة الحزمة ومطابقة البصمة، دون تثبيت أو تشغيل. |
| `AlwanCinema_P11_1_Validation_AR.md` | تقرير سابق يصف سلوك P11 وP11.1 وتجربة FFmpeg محلية على مساري ترجمة، ويسجّل أن اختبارات الاستئناف ودمج الترجمات على هاتف Android ما زالت مفتوحة. |

تحقّقنا من تطابق FFmpeg بين ModKit والسورس و`lib/arm64-v8a/libffmpeg.so` في APK بالبصمة `480defd776199b5434008565974de5bf99822371c3cd9c1f130fda2c57de6439`. ملف FileDownloader في ModKit مرجع بحسب وثائقه وتقرير P11.1. أي اختيار له أو لبديل يتطلب تحديد مالك وحيد للطابور والملفات، وفحص المصدر والرخص والتوافق.

### أين نبحث في P11.1

المسارات التالية داخل جذر السورس المرفوع. سبقت شجرة CN، ويجري التحقق من مقابلاتها عند تثبيت رأس Nuvio.

| السلوك | المسارات المرجعية |
| --- | --- |
| الخط | `composeApp/src/commonMain/kotlin/com/nuvio/app/core/ui/FontSizeSettings.kt` و`features/settings/FontSizeSettingsPage.kt` في حزمة `com.nuvio.app`. الحدّان 80% و140%، والافتراضي 100%. توجد مناطق منفصلة مثل العامة والرئيسية والبحث والتفاصيل والحلقات والمكتبة والإعدادات والملفات الشخصية والمشغل. |
| البحث العمودي | `features/search/AlwanSearchRows.kt` و`AlwanSearchSettings.kt` و`AlwanSearchFilters.kt` و`SearchScreen.kt` في `commonMain`، و`AlwanSearchFiltersTest.kt` في `commonTest`. تشمل الفلاتر نوع العمل والمزوّد والتصنيف والتقييم والسنة والترتيب. |
| مزوّد سينمانا | `features/cinemana/BuiltinCinemana.kt` ونظيره في `androidFull`، وملفات إعداد المزود واختيار جودة التنزيل وإجراء تنزيل الحلقة في `commonMain`. |
| Android والمخرجات | `features/downloads` في `androidMain` وفيه `AndroidDownloadStore.kt` و`AndroidDownloadScheduler.kt` و`AndroidDownloadTransfer.kt` و`DownloadsTransferWorker.kt` و`AlwanMkvExporter.kt` و`AlwanMkvRetryWorker.kt`. يستعمل المرجع `AlwanCinema/work/data` و`mkv` و`tmp` و`logs` و`subtitles` وفق التقرير. |

P11.1 يحافظ عند الدمج على مسارات الترجمة الأصلية والمرفقات، ويسمح بإضافة ترجمات إلى MKV موجود وإبقاء الفيديو السابق عند فشل التحقق. يضيف P11.2 سلوكًا مرجعيًا لإعادة اكتشاف الترجمات الناقصة دون إعادة تنزيل الفيديو. نجاح بناء P11.1 وتجربة FFmpeg المذكورة يغطّيان البناء وحالة دمج محددة. تبقى تجربة التطبيق والنقل والهجرة ودمج MKV على الأجهزة مطلوبة لقبول ميزات CN.
