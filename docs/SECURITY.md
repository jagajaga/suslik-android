# Security Policy

## Reporting a vulnerability

Please report security problems privately, through GitHub's
[private vulnerability reporting](https://github.com/jagajaga/suslik-android/security/advisories/new)
for this repository, not in a public issue.

Say which part is affected:

- **the app** (this repository: the `sus` engine, sign-in, passkeys, the Secrets screens, in-app updates);
- **the server** ([suslik-gateway](https://github.com/jagajaga/suslik-gateway)), which the app trusts for
  everything it shows; or
- **code inherited from Telegram X** that Suslik still uses. Problems that also affect Telegram X should be
  reported upstream too: [TGX-Android/Telegram-X](https://github.com/TGX-Android/Telegram-X).

Include the app version (Settings → *Updates*), the Android version and device, and steps to reproduce.
Suslik does not use TDLib or the Telegram network, so Telegram's bug bounty does not cover it.

This is a personal project maintained in spare time: there is no bounty and no guaranteed response time,
but reports are read and fixed.
