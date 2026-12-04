# تسمية الوسائط وترجمات CP | 4 ديسمبر 2026

- مرجع CP: `StorageMaintenance152` و`MkvExporter` لأسماء الأفلام والمواسم و`(No Sub)`؛ `k9` و`VideoModelApi$a` و`SubtitlesMapperImpl` لمصدر `allVideoInfo/id` وحقول `type` و`extention` و`file`.
- قرأنا `/storage/emulated/0/Cinemana`: مثال `ناروتو/Season 1 (No Sub) ناروتو/(No Sub) ناروتو S01 E01.mkv` و`حلم/(No Sub) حلم.mkv`. عينة CN `/storage/emulated/0/Download/cn`: 28 ملف MKV قديم برمز و28 إيصالًا مطابقًا للمسار والحجم و28 حدث نشر. لا ملفات MP4 أو ترجمة مؤقتة متبقية عند القراءة.
- فحص بيانات المصدر: ناروتو 116 أعاد SRT عربي وASS ‏special وVTT عربي. ناروتو 140 أعاد SRT وVTT عربيين. فيلم الشعوذة أعاد SRT وVTT بالعربية والإنجليزية. قراءة نطاق صغيرة أعادت 206 لملفات SRT العربية والإنجليزية وASS الحقيقي الذي يبدأ بمقطع Script Info. بعد تطبيق الفلتر لم يبق VTT في قوائم SRT/ASS.
- CN يختار اسم MKV النهائي بعد ffprobe، يسميه دون رمز، ويسجل حجز الوجهة في نفس سجل الاسترداد. يحفظ الأعمال ذات الترجمات وبلا ترجمات في الهيكل الموافق لـCP. تتعامل المكتبة مع الأسماء السابقة أيضًا. تحمل ترجمات CN اسم اللغة والصيغة وتستخدم معرّف المصدر لمنع عرض الترجمة ذاتها مرتين من مساري stream وsubtitles.
- [Rust](https://github.com/alwansan/CN/actions/runs/47357451865) نجح. [Android host](https://github.com/alwansan/CN/actions/runs/47357452108) و[بناء ARM64](https://github.com/alwansan/CN/actions/runs/47357841307) قيد التحقق. تشغيل Android للحزمة الجديدة يجب أن يثبت MKV بالاسم النظيف، وتحقق ASS، ومجلد No Sub، والاستخدام المتواصل لسجل الاسترداد.

- [APK ‏ARM64](https://github.com/alwansan/CN/actions/runs/47357841307/artifacts/15854037290) جاهز، وفحوص Android نجحت. تطابق bundle المدمج مع المصدر، ومرّت 47 حالة في اختبارات الإضافة. [تشغيل الحزمة نفسها](https://github.com/alwansan/CN/actions/runs/47360153863) مخصص لتأكيد ASS وNo Sub والتسمية النظيفة.
