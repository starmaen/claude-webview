# Claude WebView (Android)

غلاف Android أصلي يفتح https://claude.ai/ في نافذة مستقلة بدون شريط متصفح.

## المواصفات
- الحزمة: `ai.claude.webview`
- minSdk 24 / targetSdk 34 / compileSdk 34
- Kotlin 1.9.22 / AGP 8.2.2 / JDK 17
- بدون أي اعتماديات خارجية (WebView من النظام)
- JavaScript + DOM storage + Database + Cookies (طرف أول وثالث)
- حفظ الجلسة بعد تدوير الشاشة أو موت العملية
- إدارة زر الرجوع داخل صفحات الموقع
- إخفاء علامة `; wv` من User-Agent حتى لا ترفض المواقع تسجيل الدخول

## البناء عبر GitHub Actions (بدون جهاز)
- تلقائياً عند push إلى `main`
- أو يدوياً: تبويب Actions ← `Build APK` ← Run workflow

الناتج: Artifact باسم `claude-apk` يحتوي `app-debug.apk`.

## التثبيت على الهاتف
```bash
adb install -r app-debug.apk
```
أو انسخ APK إلى الهاتف وفعّل «تثبيت من مصادر غير معروفة».

## تغيير الرابط
`app/src/main/java/ai/claude/webview/MainActivity.kt` ← الثابت `START_URL`.
