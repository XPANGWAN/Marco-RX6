# MARCO RX6 — V8.78

## العربية

### إصلاحات دورة حياة التطبيق والتحديث الإجباري
- إصلاح فقدان طلب إظهار التحديث الإجباري عندما يكون فحص بدء التشغيل ما زال جارياً.
- وضع طلبات إظهار التحديث في قائمة انتظار بدلاً من إسقاطها عند وجود فحص آخر.
- إعادة إظهار التحديث الإجباري المحفوظ فور عودة التطبيق إلى المقدمة.
- إعادة محاولة عرض نافذة التحديث إذا تعذر إظهارها بسبب حالة نافذة Activity غير صالحة.
- جعل حالة التحديث المحفوظة هي المرجع عند الرجوع من الخلفية أو إعادة إنشاء Activity.
- منع تكرار طلبات فحص التحديث المتزامنة، مع فحص فوري عند العودة إلى التطبيق وفحص دوري أخف أثناء الاستخدام.
- إضافة تتبع منظم لمراحل onStart وonResume وonPause وonStop وonDestroy.
- الحفاظ على التحديث الإجباري حاجزاً قبل متابعة استخدام التطبيق.
- تحسين التعامل مع أخطاء الشبكة دون حذف حالة التحديث الإجباري المحفوظة.

## English

### App lifecycle and mandatory update fixes
- Fixed foreground update prompts being lost while the startup update check is still running.
- Queue mandatory-update display requests instead of dropping them during another check.
- Re-present a cached mandatory update immediately when the app returns to the foreground.
- Retry displaying the update dialog if the Activity window is temporarily unable to show it.
- Treat persisted mandatory-update state as authoritative across background returns and Activity recreation.
- Prevent overlapping update checks, with an immediate foreground check and lighter periodic checks while active.
- Add explicit tracking for onStart, onResume, onPause, onStop and onDestroy transitions.
- Keep mandatory updates as a gate before the user can continue using the app.
- Preserve cached mandatory-update state when network checks fail.

## Français

### Corrections du cycle de vie et des mises à jour obligatoires
- Correction des demandes d’affichage perdues lorsque la vérification initiale est encore en cours.
- Mise en file d’attente des demandes de mise à jour au lieu de les ignorer pendant une autre vérification.
- Réaffichage immédiat d’une mise à jour obligatoire enregistrée lorsque l’application revient au premier plan.
- Nouvelle tentative d’affichage si la fenêtre de l’activité n’est temporairement pas disponible.
- Utilisation de l’état obligatoire enregistré après un retour en arrière-plan ou la recréation de l’activité.
- Prévention des vérifications simultanées, avec une vérification immédiate au retour et des contrôles périodiques moins fréquents.
- Suivi explicite des étapes onStart, onResume, onPause, onStop et onDestroy.
- Conservation du blocage obligatoire avant la reprise de l’utilisation de l’application.
- Conservation de l’état enregistré en cas d’échec réseau.

## Español

### Correcciones del ciclo de vida y de las actualizaciones obligatorias
- Corregida la pérdida de solicitudes para mostrar la actualización mientras sigue activa la comprobación inicial.
- Las solicitudes de actualización se ponen en cola en lugar de descartarse durante otra comprobación.
- La actualización obligatoria guardada vuelve a mostrarse inmediatamente al regresar la aplicación al primer plano.
- Se reintenta mostrar el diálogo si la ventana de la actividad no está disponible temporalmente.
- El estado obligatorio guardado se mantiene como referencia al volver del segundo plano o recrear la actividad.
- Se evitan comprobaciones simultáneas, con una comprobación inmediata al volver y controles periódicos más ligeros.
- Seguimiento explícito de onStart, onResume, onPause, onStop y onDestroy.
- La actualización obligatoria sigue bloqueando el uso hasta que se complete.
- Se conserva el estado guardado de actualización obligatoria cuando falla la red.
