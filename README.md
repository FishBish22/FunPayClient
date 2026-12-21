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


## Current implementation (0.3.0)

- Native dark dashboard with Home, Chats, Orders, and Profile sections.
- Login inside the official FunPay website using WebView; after the `golden_key` cookie appears, the app automatically attempts API connection.
- Optional manual `golden_key` connection through the Kotlin FunPayAPI client.
- Native buyer chat list with last-message preview and unread marker.
- Selecting a buyer opens the corresponding FunPay chat page for manual replies.
- Orders section opens the official FunPay orders page.
- Session key is held in memory by the API client; it is not written to the repository or app preferences.
- No auto-replies, background message sending, or automatic order actions.

The current app version is 0.4.0. Website login now automatically attempts to connect the native chat API when a valid session cookie is detected. The FunPay API is unofficial and may change. The app must be tested with a real account/device; a successful CI build does not prove that FunPay will accept every session key or that every chat URL remains unchanged.
