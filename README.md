# Raseel — Android app

WebView shell for https://raseel.pages.dev/ with full site functionality:
login, invites, updates section (latest version + download), Telegram/WhatsApp deep links open in their apps,
file/image upload, microphone (voice recording) and camera permission,
downloads, back navigation, visible version and in-app update check
against this repo's Releases.

Build: `bash build.sh` (manual aapt2/javac/d8 pipeline, no Gradle).
GitHub Actions builds on every push to main and publishes `Raseel.apk`
as a direct .apk asset in Releases.
