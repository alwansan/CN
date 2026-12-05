# CN — Nuvio لسينمانا

نسخة Android مخصّصة لسينمانا، تبدأ من شيفرة NuvioMobile الأصلية وتستخدم مكوّناتها وتجربة استخدامها. يضيف CN مزوّد سينمانا وميزات التطبيق في وحدات واضحة، مع تكامل محدود يسمح باستيراد تحديثات Nuvio دوريًا ومراجعة أثرها.

فرع `integration/nuvio-stable-1.0.1` مبني على [إصدار NuvioMobile المستقر 1.0.1](https://github.com/NuvioMedia/NuvioMobile/releases/tag/1.0.1). نُقلت إليه إضافات CN من الفرع السابق [`integration/nuvio-initial`](https://github.com/alwansan/CN/tree/integration/nuvio-initial).

[تحميل APK ‏ARM64](https://github.com/alwansan/CN/actions/runs/47477393941/artifacts/15914826607) · [بناء Cinemana ARM64](https://github.com/alwansan/CN/actions/workflows/cn-android-baseline.yml?query=branch%3Aintegration%2Fnuvio-stable-1.0.1) · [الاستضافة ومزامنة C2](docs/C2_SYNC_AR.md) · [رخصة Nuvio](LICENSE)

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
