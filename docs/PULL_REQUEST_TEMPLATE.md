Thanks for the pull request. A few rules keep the app (and its offline demo) easy to review.

## Checklist
- [ ] **Scoped**: one problem per PR, explained in a few sentences: what changed and why.
- [ ] **Based on `spike`**, the integration branch (`main` is behind).
- [ ] **Tested**: the engine's tests (`sus/`) pass; UI changes include screenshots from the offline demo
      (server and password `demo`) at more than one screen width, before and after.
- [ ] **Same features as the Mac app**: a new or changed feature has its `// feature: <id>` marker and an entry in
      `features.yml` (see the README).
- [ ] **No private data**: demo data and test fixtures use invented people and `example.com` / `.example` addresses;
      no real names, chats, ids, tokens or keys. CI runs gitleaks and `scripts/check_public_safety.py`.
- [ ] **Style**: follow the surrounding code and [CODE_STYLE.md](CODE_STYLE.md). Files that came from Telegram X keep
      their headers; mark Suslik changes in them with a short `Suslik:` comment.

By contributing you agree that your contribution is licensed under GPL-3.0-or-later (see LICENSE and NOTICE).
