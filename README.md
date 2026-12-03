# CN — Nuvio لسينمانا

نسخة Android مخصّصة لسينمانا، تبدأ من شيفرة NuvioMobile الأصلية وتستخدم مكوّناتها وتجربة استخدامها. يضيف CN مزوّد سينمانا وميزات التطبيق في وحدات واضحة، مع تكامل محدود يسمح باستيراد تحديثات Nuvio دوريًا ومراجعة أثرها.

فرع العمل `integration/nuvio-initial` يبدأ من وثائق CN في `main` ويضم شيفرة NuvioMobile من `cmp-rewrite`. سجل الدفعة يثبت الاستيراد وفحوص Android. تُنفّذ ميزات سينمانا على دفعات حسب توجيه المالك.

[تحميل حزمة Cinemana ARM64](https://github.com/alwansan/CN/actions/runs/47153486170/artifacts/15750513033) · [بناء Cinemana ARM64](https://github.com/alwansan/CN/actions/runs/47153486170) · [الاستضافة ومزامنة C2](docs/C2_SYNC_AR.md) · [رخصة Nuvio](LICENSE)

| الوثيقة | الغرض |
| --- | --- |
| [رسالة الاستعادة](prompt/RESTORE_SESSION_AR.md) | الرابط الذي ترسله في جلسة جديدة |
| [AGENTS.md](AGENTS.md) | قواعد العمل وضوابط الواجهات والدمج |
| [الأهداف والمتطلبات](docs/OWNER_REQUIREMENTS_AR.md) | ما طلبه المالك وما بقي بحاجة إلى تفصيل |
| [دليل مزامنة Nuvio](docs/UPSTREAM_SYNC_AR.md) | التأسيس من شيفرة نظيفة وطريقة تحديثها وفحصها |
| [تصميم التكامل](docs/ARCHITECTURE_AR.md) | حدود المزوّد والبحث والتنزيل والملفات وMKV وRust |
| [المراجع والأدلة](docs/REFERENCES_AR.md) | الفروع والمواد المرفوعة وما ثبت منها |
| [الخطة](memory/PLAN_AR.md) · [القضايا المفتوحة](memory/ISSUES_AR.md) | مراحل التنفيذ ومعايير القبول والقرارات المطلوبة |
| [الذاكرة](memory/MEMORY.md) · [الحالة](memory/STATE.json) · [سجل الجلسات](memory/sessions/) | المعرفة الدائمة ونقطة العمل والأدلة |
