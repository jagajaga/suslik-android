# Security Policy

## Reporting a vulnerability

Please report security problems privately, through GitHub's
[private vulnerability reporting](https://github.com/jagajaga/suslik-android/security/advisories/new)
for this repository, not in a public issue.

Say which part is affected:

- **the app** (this repository: the `sus` engine, sign-in and setup links, passkeys, the Secrets screens, the
  widget sandbox, in-app updates);
- **the server** (the Suslik gateway and meetings service, `suslik/` in
  [jagajaga/suslik](https://github.com/jagajaga/suslik), with its setup page in `setup/`), which the app trusts
  for everything it shows; report those in that repository; or
- **code inherited from Telegram X** that Suslik still uses. Problems that also affect Telegram X should be
  reported upstream too: [TGX-Android/Telegram-X](https://github.com/TGX-Android/Telegram-X).

Include the app version (Settings → *Updates*), the Android version and device, and steps to reproduce.
Suslik does not use TDLib or the Telegram network, so Telegram's bug bounty does not cover it.

This is a personal project maintained in spare time: there is no bounty and no guaranteed response time,
but reports are read and fixed.
