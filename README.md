# FunPay Client

Unofficial Android companion for a FunPay seller.

## Current MVP
- Native dark dashboard with Home, Chats, Orders and Profile sections.
- Official FunPay website login inside Android WebView.
- Manual `golden_key` cookie entry.
- Local cookie/session clearing.
- Buyer conversations are currently displayed by the official FunPay chat page inside the app.
- No automatic replies, automatic order actions, or background account operations.

## Build and verification
GitHub Actions runs unit tests, Android lint and a debug APK build on pushes and pull requests to `main`. Download the APK from the successful workflow run's Artifacts section.

## Security
Credentials and cookies are kept in the app's local WebView cookie store. They are not sent to a third-party backend. Never share your `golden_key` or session cookies.

## Known limitations
The current version is a first functional UI foundation. Orders and a fully native parsed chat list are not implemented yet. A debug APK is not a Play Store release build.
