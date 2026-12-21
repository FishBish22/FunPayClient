# FunPayClient

Unofficial Android companion for FunPay.

## MVP
- Sign in through the official FunPay website inside the app.
- Open the FunPay chat page to view buyer conversations.
- Optionally paste a `golden_key` cookie value into the WebView session.
- No automatic replies, message sending, or background account actions.

## Build
The GitHub Actions workflow builds a debug APK on every push. Download it from the workflow run's **Artifacts** section.

## Security
The app does not upload credentials to a third-party server. Sign-in is performed on `funpay.com` in Android WebView. Do not share your session cookies or `golden_key` with anyone.
